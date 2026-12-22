package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackDriver;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackSettings;
import net.haraldkreuzer.jslimserver.core.playback.PlayerDevice;
import net.haraldkreuzer.jslimserver.core.playback.PlayingState;
import net.haraldkreuzer.jslimserver.core.playback.SeekData;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.playback.SongSources;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.PlayQueue;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.queue.PlayQueueContext;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.ExternalPlaybackState;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;

/**
 * The play queue and the playback of a player: the {@link PlayQueue}, the
 * {@link PlaybackEngine} on the player's device, and the state of the playlist (Perl: Slim::Player::Playlist, the
 * client's controller and currentPlaylist*). One per player, kept by the {@link Player} over reconnects (Perl: the
 * playlist lives until the client is forgotten); used only in the player's mailbox, the playlist state is volatile
 * for the queries.
 * <p>
 * Unlike Perl: Perl keeps the playing/streaming position only in the controller's song queue
 * (Slim::Player::Source::playingSongIndex). Java additionally keeps {@link #currentIndex} for the queries; it is
 * renumbered with the songs of the queue and follows the playing song.
 */
public final class Playback {

    private static final Logger LOGGER = LoggerFactory.getLogger(Playback.class);

    /** Jumps to an entry like the command 'playlist jump' (Perl: $client->execute(['playlist', 'jump', …])) */
    public interface Jumper {
        void jump(int index, boolean noPlay);
    }

    private final PlayerId id;
    private final PlayerSettingsService settings;
    private final SettingsStore store;
    private final Function<Collection<Long>, Iterable<Track>> library;
    /** The titles of remote URLs, shared by all players (Perl: Music::Info, the RemoteTrack object) */
    private final RemoteTitles remoteTitles;
    private final PlayerTitles titles;
    private final PlayerMailboxes mailboxes;
    private final Consumer<PlayerEvent> events;
    private final Jumper jumper;

    private final PlayQueue queue = new PlayQueue(new Context());
    private final PlaybackEngine<Song> engine;
    /** Which protocol handler plays a URL: whether an entry is an input of the player */
    private final SongSources songSources;

    /** The Track entity of each library entry of the queue, by track id */
    private final Map<Long, Track> tracksById = new HashMap<>();

    /** Java stand-in for Slim::Player::Source::playingSongIndex when the song queue is empty (see class comment) */
    private volatile int currentIndex = 0;

    /** Perl: currentPlaylistUpdateTime — epoch seconds of the last change of the playlist (status playlist_timestamp) */
    private volatile double updateTime = 0;

    /**
     * Perl: currentPlaylist — the loaded saved playlist, null for none. Perl also keeps a URL or 0 there, which
     * currentPlaylist reads as undef like no playlist.
     */
    private volatile Track loaded;

    /** Perl: currentPlaylistModified — the playlist was changed after loading it */
    private volatile boolean modified = false;
    private final BooleanSupplier shuffleInhibited;

    /**
     * @param library          the Tracks of library entries by id
     * @param titles           the titles in the player's title format
     * @param jumper           'playlist jump' for the queue
     * @param shuffleInhibited a part of the core has switched shuffle off for now ({@link ShuffleInhibitor})
     */
    public Playback(PlayerId id, PlayerDevice<Song> device, PlayerSettingsService settings, SettingsStore store,
                    Function<Collection<Long>, Iterable<Track>> library, PlayerTitles titles,
                    RemoteTitles remoteTitles, SongSources songSources, PlayerMailboxes mailboxes,
                    Consumer<PlayerEvent> events, Jumper jumper, BooleanSupplier shuffleInhibited) {
        this.id = id;
        this.remoteTitles = remoteTitles;
        this.titles = titles;
        this.shuffleInhibited = shuffleInhibited;
        this.settings = settings;
        this.store = store;
        this.library = library;
        this.mailboxes = mailboxes;
        this.events = events;
        this.jumper = jumper;
        this.songSources = songSources;
        Consumer<PlayerEvent> engineEvents = this::engineEvent;
        this.engine = new PlaybackEngine<>(id, device, songSources.forPlayer(id, queue, this::trackOf,
                device, new Settings(), engineEvents), new Driver(), engineEvents);
    }

    public PlayerId id() {
        return id;
    }

    public PlaybackEngine<Song> engine() {
        return engine;
    }

    public PlayQueue queue() {
        return queue;
    }

    /**
     * What the playback does on the engine's events before they go out: the position follows the playing song
     * (Perl _Playing), and a start from stopped is a change of the playlist — so the 'open' status push already
     * carries a new playlist_timestamp; the Radio uses it to go to Now Playing (Perl sets the time in _Playing, on
     * STMs, which is too late for it).
     */
    private void engineEvent(PlayerEvent event) {
        switch (event) {
            case PlayerEvent.NewSong song -> followPlayingSong(song.index());
            case PlayerEvent.StreamOpened opened when engine.playingState() == PlayingState.STOPPED -> touch();
            default -> { }
        }
        events.accept(event);
    }

    // =================================================================================================================
    // The transport — Perl: the controller's PlayControl, as the port's Client used it
    // =================================================================================================================

    /** Perl: $controller->play($index) — null: the next song after the streaming one */
    public void play(Integer index) {
        engine.play(index, null);
    }

    /** Perl: play with seek data — from a time into the song */
    public void play(Integer index, SeekData seek) {
        engine.play(index, seek);
    }

    /** Perl: play($index, undef, undef, $fadeIn) — the volume fades in over the seconds (null: not) */
    public void play(Integer index, Double fadeIn) {
        engine.play(index, null, fadeIn);
    }

    /** Perl: $client->isPlaying($really) — really: PLAYING; else neither stopped nor paused */
    public boolean isPlaying(boolean really) {
        return engine.isPlaying(really);
    }

    /** Perl: pause — in PAUSED it resumes, like Perl's table */
    public void pause() {
        engine.pause();
    }

    public void resume() {
        engine.resume();
    }

    /** Perl: resume($fadeIn) — null: fadeInDuration or the short fade */
    public void resume(Double fadeIn) {
        engine.resume(fadeIn);
    }

    public void stop() {
        engine.stop();
    }

    public void skip() {
        engine.skip();
    }

    /** Perl: jumpToTime($newtime) */
    public void jumpToTime(double seconds) {
        engine.jumpToTime(seconds, false, false);
    }

    /** Perl: jumpToTime("+10") / ("-10") — relative to the current position */
    public void jumpToTime(double seconds, boolean relative) {
        engine.jumpToTime(seconds, relative, false);
    }

    /** Perl: resetSongqueue($index) — null: an empty queue */
    public void resetSongqueue(Integer index) {
        if (index != null) jump(index);
        engine.resetSongqueue(index);
    }

    /**
     * Displayed elapsed time of the playing song in seconds: delegates to {@link Song#externalPlaybackState()} for
     * externally clocked streams, otherwise to the engine's own elapsed stream time.
     * Keep internal engine/rebuffer logic on {@link PlaybackEngine#playingSongElapsed()}.
     */
    public double playingSongElapsed() {
        Song song = playingSong();
        return song != null
                ? song.externalPlaybackState().map(ExternalPlaybackState::elapsedSeconds)
                        .orElseGet(() -> engine().playingSongElapsed())
                : engine().playingSongElapsed();
    }

    /** Displayed duration of the playing song in seconds (0 if unknown). */
    public double playingSongDuration() {
        return engine().playingSongDuration();
    }

    /**
     * Perl: $client->controller()->playingSongDuration() - Source::songTime($client) — what is left of the playing
     * song in seconds (negative or zero for a stream without a duration)
     */
    public double playingSongLeft() {
        return playingSongDuration() - playingSongElapsed();
    }

    /**
     * Updates the current stream title of the actively playing remote entry and publishes
     * {@link PlayerEvent.StreamTitleChanged} in the player's mailbox (e.g. when an external stream switches tracks).
     */
    public boolean notifyStreamTitle(String url, String title) {
        Song song = engine.playingSong();
        if (song == null || !song.isRemote() || !url.equals(song.getItem().url())) return false;
        String text = title != null ? title : "";
        song.setStreamTitle(text);
        remoteTitles.titleChanged(id, url, text);
        events.accept(new PlayerEvent.StreamTitleChanged(id, text));
        return true;
    }

    /** Perl: isPlaying('really') — PLAYING */
    public boolean isPlaying()   { return engine.isPlaying(true); }
    public boolean isBuffering() { return engine.buffering() > 0; }
    public boolean isPaused()    { return engine.isPaused(); }
    /** Perl: isStopped — STOPPED and no stream */
    public boolean isStopped()   { return engine.isStopped(); }

    public Song playingSong()   { return engine.playingSong(); }
    public Song streamingSong() { return engine.streamingSong(); }

    // =================================================================================================================
    // The playlist — Perl: Slim::Player::Playlist
    // =================================================================================================================

    /** Perl: count($client) */
    public int count() {
        return queue.count();
    }

    /** The entry at a position of the playing order — a library track or a remote entry */
    public QueueItem item(int index) {
        return queue.item(index);
    }

    /** Perl: track($client, $index, $refresh, $useShuffled) — null for a remote entry */
    public Track track(int index, boolean useShuffled) {
        return trackOf(useShuffled ? queue.item(index) : queue.itemUnshuffled(index));
    }

    /** The library track of a queue entry, null for a remote entry */
    public Track trackOf(QueueItem item) {
        return item instanceof LibraryTrack lt ? tracksById.get(lt.trackId()) : null;
    }

    /**
     * The title of the entry at a position as the player shows it, in its title format ({@link PlayerTitles}); of a
     * remote entry what its stream says now, also if it does not play (Perl: getCurrentTitle($client, $url, 0,
     * $meta)), and if that leaves no text in the format its {@link #currentTitle}
     */
    public String title(int index) {
        if (item(index) instanceof RemoteEntry remote) {
            return remoteMetadata(remote).flatMap(metadata -> titles.streamTitle(id, metadata))
                    .orElseGet(() -> remoteTitles.currentTitle(remote));
        }
        return standardTitle(index);
    }

    /**
     * The title of the entry at a position as clients get it (Perl: getCurrentTitle($client, $url)): of a remote entry
     * what its stream says now, as it says it ({@link RemoteTitles#currentTitle}); a library track as {@link #title}
     */
    public String currentTitle(int index) {
        return item(index) instanceof RemoteEntry remote ? remoteTitles.currentTitle(remote) : standardTitle(index);
    }

    /**
     * The name of the entry at a position, whatever plays on it (Perl: standardTitle($client, $track)): the title of a
     * remote entry, e.g. the station; a library track as {@link #title}
     */
    public String standardTitle(int index) {
        if (item(index) instanceof RemoteEntry remote) return remoteTitle(remote);
        Track track = track(index, true);
        return track != null ? titles.standardTitle(id, track) : null;
    }

    /**
     * The entry at a position as something to keep — a preset or a favorite (Perl: Jive.pm jiveFavoritesCommand with
     * playlist_index, Buttons::Common favorites_add in the playlist mode): its URL, its title (a track's title, the
     * title of a remote entry — the station, not what its stream plays now) and, for a remote entry, the picture it
     * came with. Empty for a position outside the queue.
     */
    public Optional<Playable> playable(int index) {
        if (index < 0 || index >= count()) return Optional.empty();
        QueueItem item = item(index);
        if (item instanceof RemoteEntry remote) {
            return Optional.of(Playable.audio(remote.url(), remoteTitle(remote), Optional.ofNullable(remote.image())));
        }
        Track track = trackOf(item);
        String title = track != null ? track.getTitle() : null;
        return Optional.of(Playable.audio(item.url(), title != null ? title : item.url()));
    }

    /** The title of a remote entry (Perl: RemoteTrack title, {@link RemoteTitles#title}) */
    public String remoteTitle(RemoteEntry remote) {
        return remoteTitles.title(remote);
    }

    /** Perl: getMetadataFor of the handler of a remote entry ({@link RemoteTitles#metadata}) */
    public Optional<RemoteMetadata> remoteMetadata(RemoteEntry remote) {
        return remoteTitles.metadata(remote);
    }

    /** Perl: playList($client) — the library tracks in the order they were added */
    public List<Track> tracks() {
        List<Track> result = new ArrayList<>();
        for (QueueItem item : queue.items()) {
            Track t = trackOf(item);
            if (t != null) result.add(t);
        }
        return result;
    }

    /**
     * Perl: playlistSaveCommand — what playlist save writes: with the pref saveShuffled the tracks in the order they
     * play (Perl: track($client, $shuffleitem) for each of shuffleList), else {@link #tracks()}
     */
    public List<Track> tracksToSave() {
        if (!serverSettings().queue().saveShuffled()) return tracks();
        List<Track> result = new ArrayList<>();
        for (Integer shuffleItem : queue.shuffleList()) result.add(track(shuffleItem, false));
        return result;
    }

    /**
     * Perl: statusQuery $canPredictFuture — what plays after the last entry is known: repeating all, and either not
     * shuffling or not reshuffling on repeat (the pref reshuffleOnRepeat, see playlistWrapped)
     */
    public boolean canPredictFuture() {
        return repeat() == 2 && (shuffle() == 0 || !serverSettings().queue().reshuffleOnRepeat());
    }

    /** Perl: Slim::Player::Source::playingSongIndex($client) */
    public int playingSongIndex() {
        Song song = engine.playingSong();
        return song != null ? song.getIndex() : currentIndex;
    }

    /** Perl: Slim::Player::Source::streamingSongIndex($client) */
    public int streamingSongIndex() {
        Song song = engine.streamingSong();
        return song != null ? song.getIndex() : currentIndex;
    }

    /** The position the queries show (see class comment) */
    public int currentIndex() {
        return currentIndex;
    }

    /**
     * Perl: Slim::Player::Playlist::track($client) is true — there is an entry at the playing song's position, a
     * library track or a remote one (a radio stream, an input)
     */
    public boolean hasCurrentEntry() {
        return currentEntry().isPresent();
    }

    /**
     * Perl: Slim::Music::Info::isLineIn / isDigitalInput(Playlist::url($client)) — the current entry is an input of
     * the player (linein:, source:): the engine does not stream it, the device switches to it (overridePlayback)
     */
    public boolean playsInput() {
        return currentEntry().flatMap(item -> songSources.handlerFor(item.url()))
                .filter(ProtocolHandler::isInput).isPresent();
    }

    /** Perl: valueForSourceName(Playlist::url($client)) — the input of the current entry, 0 if it is none */
    public int currentInput() {
        return currentEntry().flatMap(item -> songSources.handlerFor(item.url()).map(handler -> handler.inputValue(item.url())))
                .orElse(0);
    }

    /** The entry at the playing song's position (Perl: Playlist::song($client), Source::playingSongIndex) */
    public Optional<QueueItem> currentEntry() {
        int index = playingSongIndex();
        return index >= 0 && index < queue.count() ? Optional.ofNullable(queue.item(index)) : Optional.empty();
    }

    /** The track at {@link #currentIndex}, null for a remote entry or an empty queue */
    public Track currentTrack() {
        return currentIndex < queue.count() ? track(currentIndex, true) : null;
    }

    /** Sets the position to an entry and returns its track (play and jump) */
    public Track jump(int index) {
        if (queue.isEmpty()) return null;
        currentIndex = Math.max(0, Math.min(count() - 1, index));
        return currentTrack();
    }

    /**
     * The playing song has moved on (gapless, skip, repeat): the position follows it
     */
    private void followPlayingSong(int index) {
        currentIndex = index;
    }

    /** Perl: addTracks with library tracks — the Tracks are known already */
    public int addTracks(List<Track> tracks, boolean insert) {
        List<QueueItem> items = new ArrayList<>(tracks.size());
        for (Track track : tracks) items.add(toItem(track));
        int added = queue.add(items, insert);
        pruneTracks();
        return added;
    }

    /** Perl: addTracks($client, $tracksRef, $insert) — the Tracks of library entries are read from the library */
    public int add(List<? extends QueueItem> items, boolean insert) {
        enter(items);
        int added = queue.add(items, insert);
        pruneTracks();
        return added;
    }

    /**
     * The queue at one moment, to put it back later as it was: the entries (with what a remote entry knows), their
     * playing order, the playing position, the loaded saved playlist and whether it was changed
     */
    public record Snapshot(List<QueueItem> items, List<Integer> order, int index, Track loaded, boolean modified) {
        public Snapshot {
            items = List.copyOf(items);
            order = List.copyOf(order);
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(queue.items(), queue.shuffleList(), playingSongIndex(), loaded, modified);
    }

    /** The queue as in the snapshot, without the position (the caller jumps to it) — the caller stopped and cleared it */
    public void restore(Snapshot snapshot) {
        enter(snapshot.items());
        queue.restore(snapshot.items(), snapshot.order());
        loaded = snapshot.loaded();
        modified = snapshot.modified();
    }

    /** Perl: removeTrack($client, $tracknum, $nTracks) — the number of removed entries */
    public int remove(int tracknum, int nTracks) {
        int removed = queue.remove(tracknum, nTracks);
        pruneTracks();
        return removed;
    }

    /** Perl: removeMultipleTracks($client, $tracks) — removes all entries with the URLs of these */
    public void removeAll(Collection<? extends QueueItem> toRemove) {
        List<String> urls = new ArrayList<>();
        for (QueueItem item : toRemove) urls.add(item.url());
        queue.removeAll(urls);
        pruneTracks();
    }

    /** Perl: moveSong($client, $src, $dest, $size) */
    public void move(int src, int dest, int size) {
        queue.move(src, dest, size);
    }

    /** Perl: reshuffle($client, $dontpreservecurrsong) */
    public void reshuffle(boolean dontPreserveCurrentSong) {
        queue.reshuffle(dontPreserveCurrentSong);
    }

    /** Perl: stopAndClear($client) — Bug 11447 - have to stop player and clear song queue */
    public void stopAndClear() {
        engine.stop();
        engine.resetSongqueue(null);
        currentIndex = 0;
        loaded = null;
        queue.clear();
        tracksById.clear();
    }

    private LibraryTrack toItem(Track track) {
        if (track.getId() == null) throw new IllegalArgumentException("Track without id: " + track.getUrl());
        tracksById.put(track.getId(), track);
        return new LibraryTrack(track.getId(), track.getUrl());
    }

    /**
     * Entries come into the queue: the Tracks of the library entries not known yet are read, the remote entries become
     * known to the server ({@link RemoteTitles#entered})
     */
    private void enter(List<? extends QueueItem> items) {
        List<Long> missing = new ArrayList<>();
        for (QueueItem item : items) {
            switch (item) {
                case LibraryTrack track -> {
                    if (!tracksById.containsKey(track.trackId())) missing.add(track.trackId());
                }
                case RemoteEntry remote -> remoteTitles.entered(remote);
            }
        }
        if (!missing.isEmpty()) library.apply(missing).forEach(track -> tracksById.put(track.getId(), track));
    }

    /** Forget the Tracks of entries that left the queue */
    private void pruneTracks() {
        Set<Long> ids = new HashSet<>();
        for (QueueItem item : queue.items()) {
            if (item instanceof LibraryTrack lt) ids.add(lt.trackId());
        }
        tracksById.keySet().retainAll(ids);
    }

    /**
     * Perl: Playlist::shuffle($client) — 0 off, 1 by track, 2 by album; 0 while a part of the core inhibits it
     * (Random Mix, {@link ShuffleInhibitor})
     */
    public int shuffle() {
        if (shuffleInhibited.getAsBoolean()) return 0;
        return playerSettings().playback().shuffle().ordinal();
    }

    /** Perl: Playlist::shuffle($client, $shuffle) — out of range the highest or lowest */
    public void shuffle(int mode) {
        PlayerSettings.Shuffle shuffle = PlayerSettings.Shuffle.values()[clamp(mode, PlayerSettings.Shuffle.values().length)];
        settings.update(PlayerSettings.AREA, id, s -> s.withPlayback(s.playback().withShuffle(shuffle)));
        events.accept(new PlayerEvent.ShuffleChanged(id,shuffle()));
    }

    /** Perl: Playlist::repeat($client) — 0 off, 1 song, 2 playlist */
    public int repeat() {
        return playerSettings().playback().repeat().ordinal();
    }

    /** Perl: Playlist::repeat($client, $repeat) — out of range the highest or lowest */
    public void repeat(int mode) {
        PlayerSettings.Repeat repeat = PlayerSettings.Repeat.values()[clamp(mode, PlayerSettings.Repeat.values().length)];
        settings.update(PlayerSettings.AREA, id, s -> s.withPlayback(s.playback().withRepeat(repeat)));
        events.accept(new PlayerEvent.RepeatChanged(id,repeat()));
    }

    private static int clamp(int mode, int count) {
        return Math.max(0, Math.min(count - 1, mode));
    }

    private PlayerSettings playerSettings() {
        return settings.get(PlayerSettings.AREA, id);
    }

    private ServerSettings serverSettings() {
        return store.get(ServerSettings.AREA);
    }

    /**
     * Perl: refreshPlaylist($client, $index) — the playlist screen of the old players shows the entry (null: the
     * playing song); the screen follows the event (core.screen NowPlaying)
     */
    public void refresh(Integer index) {
        events.accept(new PlayerEvent.PlaylistRefresh(id,index, false));
    }

    // =================================================================================================================
    // The state of the playlist — Perl: currentPlaylistUpdateTime, currentPlaylist, currentPlaylistModified
    // =================================================================================================================

    public double updateTime() {
        return updateTime;
    }

    /** Perl: currentPlaylistUpdateTime(Time::HiRes::time()) — the playlist changed now */
    public void touch() {
        updateTime = System.currentTimeMillis() / 1000.0;
    }

    /** Perl: Slim::Player::Client currentPlaylist — the loaded saved playlist, null for none */
    public Track loaded() {
        return loaded;
    }

    public void loaded(Track playlist) {
        loaded = playlist;
    }

    public boolean modified() {
        return modified;
    }

    public void modified(boolean modified) {
        this.modified = modified;
    }

    // =================================================================================================================
    // What the queue and the engine ask of the player
    // =================================================================================================================

    /** What the play queue asks about this player — Perl: the calls of Slim::Player::Playlist */
    private final class Context implements PlayQueueContext {

        @Override
        public void changed() {
            events.accept(new PlayerEvent.PlaylistChanged(id));
            // after the whole operation, which may be made of several changes
            mailboxes.of(id).post(engine::playQueueChanged);
        }

        @Override
        public int shuffleMode() {
            return shuffle();
        }

        @Override
        public OptionalInt maxLength() {
            return serverSettings().queue().maxLength();
        }

        @Override
        public boolean balancedShuffle() {
            return serverSettings().queue().balancedShuffle();
        }

        /** Of a remote entry the one its handler tells (Perl: getMetadataFor) */
        @Override
        public String artistOf(QueueItem item) {
            String artist = switch (item) {
                case LibraryTrack library -> {
                    Track track = trackOf(library);
                    yield track != null && track.getPrimaryArtist() != null ? track.getPrimaryArtist().getName() : null;
                }
                case RemoteEntry remote -> remoteMetadata(remote).map(RemoteMetadata::artist).orElse(null);
            };
            return artist != null ? artist : "";
        }

        @Override
        public Long albumOf(QueueItem item) {
            Track track = trackOf(item);
            if (track == null || Boolean.TRUE.equals(track.getRemote())) return null;
            return track.getAlbum() != null ? track.getAlbum().getId() : Long.valueOf(0L);
        }

        @Override
        public int playingIndex() {
            return playingSongIndex();
        }

        @Override
        public int streamingIndex() {
            return streamingSongIndex();
        }

        /** Perl: $client->isPlaying without 'really' — neither stopped nor paused (removeTrack: playmode eq 'play') */
        @Override
        public boolean isPlaying() {
            return engine.isPlaying(false);
        }

        @Override
        public void stop() {
            engine.stop();
        }

        /**
         * Renumbers the songs of the queue and the Java position the same way (see class comment)
         */
        @Override
        public void renumber(IntUnaryOperator newPosition) {
            for (Song song : engine.songqueue()) {
                song.setIndex(newPosition.applyAsInt(song.getIndex()));
            }
            currentIndex = newPosition.applyAsInt(currentIndex);
        }

        /** Perl: $client->execute(['playlist', 'jump', $index, undef, $noplay]) */
        @Override
        public void jump(int index, boolean noplay) {
            jumper.jump(index, noplay);
        }

        @Override
        public void refresh(Integer index) {
            Playback.this.refresh(index);
        }

        /** browseplaylistindex could return a non-sensical number if we are not in playlist mode */
        @Override
        public void refreshKeepingView() {
            events.accept(new PlayerEvent.PlaylistRefresh(id,null, true));
        }

        /** TODO Perl: $client->showBriefly({line => [undef, $errorMsg], jive => {type => 'popupplay', …}}) */
        @Override
        public void playlistFull(int added, int requested) {
            LOGGER.warn("{}: addTracks: the playlist is {} ({} of {} added)", id, added == 0 ? "full" : "almost full",
                    added, requested);
        }
    }

    /** The settings the playback reads */
    private final class Settings implements PlaybackSettings {

        @Override
        public boolean prioritizeNative() {
            return serverSettings().streaming().preferNativeFormat();
        }

        @Override
        public Integer maxBitrate() {
            OptionalInt maxBitrate = playerSettings().streaming().maxBitrate();
            return maxBitrate.isPresent() ? maxBitrate.getAsInt() : null;
        }

        @Override
        public int bufferSecs() {
            return (int) serverSettings().streaming().buffer().toSeconds();
        }

        @Override
        public int replayGainMode() {
            return playerSettings().audio().replayGain().ordinal();
        }

        @Override
        public double remoteReplayGain() {
            return playerSettings().audio().remoteReplayGain();
        }

        @Override
        public int repeat() {
            return Playback.this.repeat();
        }
    }

    /** Repeat, the reshuffle when the playlist starts over, and the timer of the player's mailbox */
    private final class Driver implements PlaybackDriver {

        @Override
        public int repeat() {
            return Playback.this.repeat();
        }

        /** Perl: nextsong — reshuffle when a shuffled playlist starts over with repeat on (pref reshuffleOnRepeat) */
        @Override
        public boolean playlistWrapped() {
            if (shuffle() == 0 || !serverSettings().queue().reshuffleOnRepeat()) return false;
            queue.reshuffle(true);
            touch();   // bug 17643
            return true;
        }

        @Override
        public double fadeInDuration() {
            return playerSettings().audio().fadeIn().toMillis() / 1000.0;
        }

        @Override
        public void schedule(Runnable task, Duration delay) {
            mailboxes.of(id).schedule(task, delay);
        }
    }
}
