package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import net.haraldkreuzer.jslimserver.core.menu.info.StreamInfoMenu;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import jakarta.annotation.PostConstruct;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.GenreList;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.info.InfoMenu;
import net.haraldkreuzer.jslimserver.core.menu.info.TrackInfoMenu;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.PlayerScrobblerSettings.QueuedTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scrobbles what a player plays (Perl: Slim::Plugin::AudioScrobbler::Plugin): Now Playing at a new song, the song
 * when it ends after half its length or 4 minutes of listening (pauses not counted), through a queue per player
 * that survives a Last.fm that cannot be reached; "Love this track" in the track info of the playing song.
 * <p>
 * Radio: a song is a title of the stream with artist and title (Perl: getMetadataFor of the HTTP handler, "Artist -
 * Title"), not the start of the station. Without a duration it counts as heard after 30 seconds; it is scrobbled with
 * the source R only with "include radio", but always Now Playing and always when loved (Perl: checkScrobble).
 * <p>
 * Threads: a player's session and queue are only touched in its mailbox. The player events come from there
 * (PlaybackEngine); the disconnect comes from the network thread and is passed into it; {@link #love} goes there
 * itself, because it is called from anywhere — the entry of the track info is opened by a query that runs on the
 * caller's thread (trackinfo items needs no player), the action loveTrack in the mailbox. The map is shared by the
 * players, hence concurrent. The answers of Last.fm come on other threads and post into the mailbox.
 * <p>
 * One batch of a player at a time is on its way to Last.fm (Perl: submitScrobble takes it out of the queue before the
 * POST): what ends in the meantime waits in the queue, and the answer sends what waits. Unlike Perl, a failed batch
 * is not tried again after 5 seconds: it stays in the queue and goes with the next song.
 */
@Component
@ConditionalOnPlugin(value = AudioScrobblerPlugin.ID, enabledByDefault = AudioScrobblerPlugin.ENABLED_BY_DEFAULT)
public class AudioScrobbler {

    private static final Logger LOGGER = LoggerFactory.getLogger(AudioScrobbler.class);
    private static final int MAX_QUEUE_SIZE = 200;
    /** Audioscrobbler 1.2.1: at most 50 tracks per submission */
    private static final int BATCH = 50;

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final SettingsStore serverSettings;
    private final PlayerSettingsService playerSettings;
    private final AudioScrobblerClient client;
    private final GenreList genres;
    private final TrackInfoMenu trackInfo;
    private final StreamInfoMenu streamInfo;
    private final Clock clock;

    private final Map<PlayerId, ActiveTrackSession> activeSessions = new ConcurrentHashMap<>();
    /** The players whose batch is on its way to Last.fm: the next waits for its answer */
    private final Set<PlayerId> submitting = ConcurrentHashMap.newKeySet();

    @Autowired
    public AudioScrobbler(Players players, PlayerMailboxes mailboxes, SettingsStore serverSettings,
                          PlayerSettingsService playerSettings, AudioScrobblerClient client, GenreList genres,
                          TrackInfoMenu trackInfo, StreamInfoMenu streamInfo) {
        this(players, mailboxes, serverSettings, playerSettings, client, genres, trackInfo, streamInfo,
                Clock.systemUTC());
    }

    AudioScrobbler(Players players, PlayerMailboxes mailboxes, SettingsStore serverSettings,
                   PlayerSettingsService playerSettings, AudioScrobblerClient client, GenreList genres,
                   TrackInfoMenu trackInfo, StreamInfoMenu streamInfo, Clock clock) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.serverSettings = serverSettings;
        this.playerSettings = playerSettings;
        this.client = client;
        this.genres = genres;
        this.trackInfo = trackInfo;
        this.streamInfo = streamInfo;
        this.clock = clock;
    }

    /** Perl: Slim::Menu::TrackInfo->registerInfoProvider(lfm_love => before => 'top') */
    @PostConstruct
    void registerTrackInfo() {
        trackInfo.register(new InfoMenu.Provider<>("lfm_love", null, "top", null, null, false,
                (context, about) -> loveEntry(context, about.track().getUrl())));
        streamInfo.register(new InfoMenu.Provider<>("lfm_love", null, "top", null, null, false,
                (context, about) -> loveEntry(context, about.track().getUrl())));
    }

    /**
     * Perl: setChange 'account' → changeAccount — to none: the song that plays is not scrobbled and the queue goes;
     * to another account: of the queue only the latest song stays
     */
    @EventListener
    public void onAccountChanged(SettingsChanged.PerPlayer<PlayerScrobblerSettings> change) {
        if (change.before().account().equals(change.after().account())) return;
        PlayerId id = change.playerId();
        if (change.after().account().isEmpty()) {
            activeSessions.remove(id);
            playerSettings.update(PlayerScrobblerSettings.AREA, id, s -> s.withQueue(List.of()));
        } else if (change.after().queue().size() > 1) {
            LOGGER.warn("{}: changed scrobble accounts with {} queued songs, only the latest stays", id,
                    change.after().queue().size());
            playerSettings.update(PlayerScrobblerSettings.AREA, id, s -> s.withQueue(s.queue().isEmpty() ? List.of()
                    : List.of(s.queue().getLast())));
        }
    }

    /**
     * A song starts: the one before ends. A station that starts is no song yet (Perl: newsongCallback ignores the
     * newsong of a stream without a duration); its titles are.
     */
    @EventListener
    public void onNewSong(PlayerEvent.NewSong event) {
        PlayerId id = event.playerId();
        boolean station = playingSong(id).map(Song::isLive).orElse(false);
        songChanged(id, !station);
    }

    /** Perl: setCurrentTitle → playlist newsong — a new title of the stream is a new song */
    @EventListener
    public void onStreamTitleChanged(PlayerEvent.StreamTitleChanged event) {
        songChanged(event.playerId(), true);
    }

    /** the song before ends and is scrobbled if it was listened to long enough; the one that plays now begins */
    private void songChanged(PlayerId id, boolean begins) {
        long nowMillis = clock.millis();
        finishCurrentSession(id, nowMillis);
        if (!begins) return;

        Optional<Account> account = activeAccountFor(id);
        if (account.isEmpty()) return;

        AudioScrobblerSettings global = serverSettings.get(AudioScrobblerSettings.AREA);
        currentSong(id, global).ifPresent(current -> {
            if (current.track.isEligible()) {
                activeSessions.put(id, new ActiveTrackSession(current, nowMillis));
                client.reportNowPlaying(account.get(), current.track);
            }
        });
    }

    @EventListener
    public void onPlaybackStateChanged(PlayerEvent.PlaybackStateChanged event) {
        PlayerId id = event.playerId();
        long nowMillis = clock.millis();

        switch (event.state()) {
            case PAUSED -> {
                ActiveTrackSession session = activeSessions.get(id);
                if (session != null) session.pause(nowMillis);
            }
            case PLAYING -> {
                ActiveTrackSession session = activeSessions.get(id);
                if (session != null) session.resume(nowMillis);
            }
            case STOPPED -> finishCurrentSession(id, nowMillis);
        }
    }

    /** published by the network thread: the session ends in the player's mailbox */
    @EventListener
    public void onDisconnected(PlayerEvent.Disconnected event) {
        PlayerId id = event.playerId();
        long nowMillis = clock.millis();
        mailboxes.of(id).post(() -> finishCurrentSession(id, nowMillis));
    }

    // =================================================================================================================
    // Love this track
    // =================================================================================================================

    /**
     * Perl: infoLoveTrack — only for the song that is playing and being scrobbled: an entry that loves it when it is
     * opened and tells so (infoLoveTrackSubmit, PLUGIN_AUDIOSCROBBLER_TRACK_LOVED).
     */
    List<DisplayEntry> loveEntry(MenuContext context, String url) {
        Player player = context.player();
        if (player == null) return List.of();
        PlayerId id = player.id();
        ActiveTrackSession session = activeSessions.get(id);
        if (session == null || !session.scrobbles || !session.url.equals(url)) return List.of();
        if (activeAccountFor(id).isEmpty()) return List.of();
        return List.of(new DisplayEntry.Lazy(MenuText.token("PLUGIN_AUDIOSCROBBLER_LOVE_TRACK"), () -> {
            love(id, url);
            return List.of(new DisplayEntry.Text(MenuText.token("PLUGIN_AUDIOSCROBBLER_TRACK_LOVED")));
        }, false));
    }

    /**
     * Perl: loveTrack — loves the playing song (url empty: whatever plays): it is scrobbled at once with the rating L,
     * also before half of it was heard (checkScrobble with checktime 0), and not again when it ends; a song already
     * scrobbled and still in the queue gets the rating there. Unlike Perl: Perl also told mysqueezebox.com
     * (submitLoveTrack), a service that no longer exists. Runs in the player's mailbox (at once if called from there),
     * so it cannot meet the end of the song half-way.
     *
     * @return whether a song was loved
     */
    public boolean love(PlayerId id, String url) {
        return mailboxes.of(id).call(() -> loveInMailbox(id, url));
    }

    private boolean loveInMailbox(PlayerId id, String url) {
        Optional<Account> account = activeAccountFor(id);
        if (account.isEmpty()) return false;
        ActiveTrackSession session = activeSessions.get(id);
        if (session == null || (url != null && !url.isBlank() && !url.equals(session.url))) return false;
        if (session.submitted) {
            markLovedInQueue(id, session.track);
        } else {
            session.submitted = true;
            queueAndSubmit(id, account.get(), session.track.withLoved(true));
        }
        LOGGER.debug("{}: loved {} - {}", id, session.track.artist(), session.track.title());
        return true;
    }

    private void markLovedInQueue(PlayerId id, QueuedTrack track) {
        playerSettings.update(PlayerScrobblerSettings.AREA, id, s -> s.withQueue(s.queue().stream()
                .map(queued -> queued.withLoved(false).equals(track.withLoved(false)) ? queued.withLoved(true) : queued)
                .toList()));
    }

    // =================================================================================================================
    // Scrobbling
    // =================================================================================================================

    private void finishCurrentSession(PlayerId id, long nowMillis) {
        ActiveTrackSession previous = activeSessions.remove(id);
        if (previous == null || previous.submitted || !previous.scrobbles
                || !previous.hasReachedThreshold(nowMillis)) return;

        Optional<Account> account = activeAccountFor(id);
        if (account.isEmpty()) return;
        queueAndSubmit(id, account.get(), previous.track);
    }

    /** the track into the player's queue (it survives a Last.fm that cannot be reached), then the queue to Last.fm */
    private void queueAndSubmit(PlayerId id, Account account, QueuedTrack track) {
        playerSettings.update(PlayerScrobblerSettings.AREA, id, s -> {
            List<QueuedTrack> queue = new ArrayList<>(s.queue());
            if (queue.size() >= MAX_QUEUE_SIZE) queue.removeFirst();
            queue.add(track);
            return s.withQueue(queue);
        });
        submitNext(id, account);
    }

    /**
     * The first batch of the queue to Last.fm, unless one is on its way. The answer comes into the player's mailbox:
     * the batch leaves the queue, and what still waits goes next; after a failure all stays for the next song.
     */
    private void submitNext(PlayerId id, Account account) {
        List<QueuedTrack> queue = playerSettings.get(PlayerScrobblerSettings.AREA, id).queue();
        if (queue.isEmpty() || !submitting.add(id)) return;
        List<QueuedTrack> batch = List.copyOf(queue.subList(0, Math.min(queue.size(), BATCH)));
        // also an answer that ends in an exception ends the submission, or the player would never send again
        client.submitTracks(account, batch).whenComplete((success, failure) -> mailboxes.of(id).post(() -> {
            submitting.remove(id);
            if (!Boolean.TRUE.equals(success)) return;
            removeFromQueue(id, batch);
            activeAccountFor(id).ifPresent(next -> submitNext(id, next));
        }));
    }

    /** the songs Last.fm took leave the queue; a song loved after it was sent is found with its old rating */
    private void removeFromQueue(PlayerId id, List<QueuedTrack> sent) {
        playerSettings.update(PlayerScrobblerSettings.AREA, id, s -> {
            List<QueuedTrack> remaining = new ArrayList<>(s.queue());
            sent.forEach(track -> {
                if (!remaining.remove(track)) remaining.remove(track.withLoved(!track.loved()));
            });
            return s.withQueue(remaining);
        });
    }

    private Optional<Account> activeAccountFor(PlayerId id) {
        AudioScrobblerSettings global = serverSettings.get(AudioScrobblerSettings.AREA);
        if (!global.enableScrobbling()) return Optional.empty();

        PlayerScrobblerSettings perPlayer = playerSettings.get(PlayerScrobblerSettings.AREA, id);
        return perPlayer.account().flatMap(global::findAccount);
    }

    /**
     * The song that plays, as it is scrobbled
     *
     * @param url       what love names it by
     * @param scrobbles scrobbled when it ends (a title of a stream only with "include radio"), else only when loved
     */
    private record Current(QueuedTrack track, String url, boolean scrobbles) {
    }

    private Optional<Song> playingSong(PlayerId id) {
        return players.of(id).flatMap(Player::playback).map(Playback::playingSong);
    }

    private Optional<Current> currentSong(PlayerId id, AudioScrobblerSettings global) {
        Playback playback = players.of(id).flatMap(Player::playback).orElse(null);
        Song song = playback == null ? null : playback.playingSong();
        if (song == null) return Optional.empty();
        if (song.isRemote()) {
            return song.getItem() instanceof RemoteEntry remote ? streamSong(id, playback, song, remote, global)
                    : Optional.empty();
        }
        return librarySong(id, song, global);
    }

    private Optional<Current> librarySong(PlayerId id, Song song, AudioScrobblerSettings global) {
        Track track = song.getTrack();
        if (track == null) return Optional.empty();

        String title = track.getTitle();
        String artist = track.getPrimaryArtist() != null ? track.getPrimaryArtist().getName() : null;
        String album = track.getAlbum() != null ? track.getAlbum().getTitle() : null;
        int trackNum = track.getTracknum() != null ? track.getTracknum() : 0;
        int durationSecs = (int) Math.round(song.getDuration());

        if (global.isIgnored(artist, album, title, genresOf(track))) {
            LOGGER.debug("{}: Track ignored by AudioScrobbler filter: {} - {}", id, artist, title);
            return Optional.empty();
        }
        return Optional.of(new Current(new QueuedTrack(artist, title, Optional.ofNullable(album), trackNum,
                durationSecs, clock.millis() / 1000L, "P", false), track.getUrl(), true));
    }

    /**
     * Perl: _getMetadata with getMetadataFor of the stream's handler — artist and title needed; the source R (Perl:
     * audioScrobblerSource of Protocols::HTTP)
     */
    private Optional<Current> streamSong(PlayerId id, Playback playback, Song song, RemoteEntry remote,
                                         AudioScrobblerSettings global) {
        RemoteMetadata meta = playback.remoteMetadata(remote).orElse(null);
        if (meta == null || isBlank(meta.artist()) || isBlank(meta.title())) return Optional.empty();
        if (global.isIgnored(meta.artist(), meta.album(), meta.title(), List.of())) {
            LOGGER.debug("{}: Stream title ignored by AudioScrobbler filter: {} - {}", id, meta.artist(), meta.title());
            return Optional.empty();
        }
        int durationSecs = (int) Math.round(song.getDuration());
        return Optional.of(new Current(new QueuedTrack(meta.artist(), meta.title(), Optional.ofNullable(meta.album()),
                0, durationSecs, clock.millis() / 1000L, "R", false), remote.url(), global.includeRadio()));
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /** the genres of a track in the library (a query: the entity's genres are lazy and there is no session here) */
    private List<String> genresOf(Track track) {
        return track.getId() == null ? List.of() : genres.namesOfTrack(track.getId());
    }

    private static final class ActiveTrackSession {
        final QueuedTrack track;
        final String url;
        final boolean scrobbles;
        long accumulatedMillis = 0;
        long lastResumeMillis;
        boolean playing = true;
        /** scrobbled already (loved before it ended): not again at its end */
        boolean submitted = false;

        ActiveTrackSession(Current current, long nowMillis) {
            this.track = current.track();
            this.url = current.url();
            this.scrobbles = current.scrobbles();
            this.lastResumeMillis = nowMillis;
        }

        void pause(long nowMillis) {
            if (playing) {
                accumulatedMillis += Math.max(0, nowMillis - lastResumeMillis);
                playing = false;
            }
        }

        void resume(long nowMillis) {
            if (!playing) {
                lastResumeMillis = nowMillis;
                playing = true;
            }
        }

        boolean hasReachedThreshold(long nowMillis) {
            long total = accumulatedMillis + (playing ? Math.max(0, nowMillis - lastResumeMillis) : 0);
            return total >= track.requiredPlayMillis();
        }
    }
}
