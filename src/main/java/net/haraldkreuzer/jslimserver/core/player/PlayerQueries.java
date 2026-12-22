package net.haraldkreuzer.jslimserver.core.player;

import java.util.Optional;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.springframework.stereotype.Component;

/**
 * Reads what a player is doing ({@link PlayerStatus}) in its mailbox (Perl: the client side of statusQuery and the
 * player queries): the {@link Player}, its {@link Playback} and its settings (PlayerSettings).
 */
@Component
public class PlayerQueries {

    private static final CurrentImage NO_IMAGE = new CurrentImage.None(false);

    private final PlayerMailboxes mailboxes;
    private final PlayerSettingsService settings;
    private final Players players;
    private final RemoteTitles remoteTitles;

    public PlayerQueries(PlayerMailboxes mailboxes, PlayerSettingsService settings, Players players,
                         RemoteTitles remoteTitles) {
        this.remoteTitles = remoteTitles;
        this.mailboxes = mailboxes;
        this.settings = settings;
        this.players = players;
    }

    /** null if the player is unknown or has not sent its HELO yet */
    public PlayerStatus status(PlayerId id) {
        return mailboxes.of(id).call(() -> players.of(id)
                .flatMap(player -> player.playback().map(playback -> status(player, playback)))
                .orElse(null));
    }

    /** The play queue as it is now; empty if the player is unknown or has not sent its HELO yet */
    public Optional<QueueView> queue(PlayerId id) {
        return mailboxes.of(id).call(() -> players.of(id).flatMap(Player::playback).map(QueueView::of));
    }

    /**
     * The entry at a position of the playing order (Perl: Slim::Player::Playlist::song); empty for a position without
     * one, an unknown player or before its HELO
     */
    public Optional<QueueItem> queued(PlayerId id, int index) {
        return mailboxes.of(id).call(() -> players.of(id).flatMap(Player::playback)
                .map(playback -> playback.item(index)));
    }

    /**
     * Perl: $client->currentSongForUrl($url) — how the URL was converted for the player, while it streams or plays it
     * or has played it last; empty if the player gets it as it is
     */
    public Optional<Song.Conversion> conversion(PlayerId id, String url) {
        return mailboxes.of(id).call(() -> players.of(id).flatMap(Player::playback)
                .flatMap(playback -> playback.engine().songqueue().reversed().stream()
                        .filter(song -> song.getItem().url().equals(url)).findFirst())
                .map(Song::getConversion));
    }

    /**
     * Perl: $client->isStopped — the playback is stopped, whatever the power (a player that power off paused is not
     * stopped, though its status says 'stop'); false if the player is unknown
     */
    public boolean stopped(PlayerId id) {
        return mailboxes.of(id).call(() -> players.of(id).flatMap(Player::playback).map(Playback::isStopped)
                .orElse(false));
    }

    /**
     * Perl: Web::Graphics artworkRequest for /music/current — the image of the player's current entry
     * (Playlist::track): the cover of a library track, the image of a remote entry (with a handler); none without an
     * entry or image.
     */
    public CurrentImage currentImage(PlayerId id) {
        return mailboxes.of(id).call(() -> players.of(id).flatMap(Player::playback)
                .flatMap(playback -> playback.currentEntry().map(entry -> image(playback, entry)))
                .orElse(NO_IMAGE));
    }

    /** The image of what any player plays now, for a request that names no player (Perl: Web::HTTP clientRandom) */
    public CurrentImage currentImageOfAnyPlayer() {
        return players.all().stream().findFirst().map(player -> currentImage(player.id())).orElse(NO_IMAGE);
    }

    private CurrentImage image(Playback playback, QueueItem entry) {
        if (entry instanceof RemoteEntry remote) {
            return remoteTitles.image(remote).<CurrentImage>map(CurrentImage.Remote::new)
                    .orElse(new CurrentImage.None(true));
        }
        Track track = playback.trackOf(entry);
        return track != null && track.getCoverid() != null ? new CurrentImage.Cover(track.getCoverid()) : NO_IMAGE;
    }

    private PlayerStatus status(Player device, Playback playback) {
        PlayerSettings player = settings.get(PlayerSettings.AREA, device.id());
        boolean connected = device.connected();
        boolean on = player.power().on();

        // Perl: Source::_returnPlayMode — 'stop' while the player is off, also when power off paused it; else stop
        // only when stopped without a stream (STOPPED-TRACKWAIT is starting: play, e.g. Line-In or a radio being
        // resolved)
        PlayerStatus.Mode mode = !on || playback.isStopped() ? PlayerStatus.Mode.STOP
                : playback.isPaused() ? PlayerStatus.Mode.PAUSE : PlayerStatus.Mode.PLAY;

        Track saved = playback.loaded();

        return new PlayerStatus(
                player.name() != null && !player.name().isEmpty() ? player.name() : null,
                connected,
                device.remoteAddress().filter(a -> connected)
                        .map(a -> a.getAddress().getHostAddress() + ":" + a.getPort()).orElse(null),
                true,
                on,
                device.signalStrength().orElse(null),
                mode,
                // Perl: $client->isPlaying() && !$client->isPlaying('really') — starting (TRACKWAIT) or buffering
                !playback.isStopped() && !playback.isPaused() && !playback.isPlaying(),
                song(playback),
                sleep(device),
                mixer(device.profile(), player),
                player.playback().repeat().ordinal(),
                // Perl: Playlist::shuffle($client) — 0 while Random Mix runs
                playback.shuffle(),
                device.sequenceNumber().orElse(null),
                saved != null ? new PlayerStatus.SavedPlaylist(saved.getId(), saved.getTitle(), playback.modified())
                        : null,
                playback.count(),
                playback.currentIndex(),
                playback.updateTime(),
                player.audio().digitalVolumeControl() ? 1 : 0,
                // Perl: needsUpgrade, isUpgrading
                device.needsUpgrade(),
                device.upgrading(),
                device.idle());
    }

    /**
     * Perl: if (my $song = $client->playingSong()) — the engine keeps the last song after stop. Perl:
     * Music::Info::canSeek — delegates to {@link Song#canSeek()} so status and playback agree.
     */
    private static PlayerStatus.Song song(Playback playback) {
        Song song = playback.playingSong();
        if (song == null) return null;
        boolean remote = song.isRemote();
        return new PlayerStatus.Song(remote, remote ? playback.currentTitle(song.getIndex()) : null,
                playback.playingSongElapsed(), song.getDuration(), song.canSeek());
    }

    /** Perl: if ($client->currentSleepTime()) — sleepTime - now, at least 0 */
    private static PlayerStatus.Sleep sleep(Player player) {
        if (player.sleepMinutes() == 0) return null;
        double left = player.sleepTime() - System.currentTimeMillis() / 1000.0;
        return new PlayerStatus.Sleep(player.sleepMinutes(), Math.max(0, left));
    }

    private static PlayerStatus.Mixer mixer(DeviceProfile profile, PlayerSettings player) {
        PlayerSettings.Audio audio = player.audio();
        return new PlayerStatus.Mixer(
                audio.volume(),
                player.playback().muted(),
                audio.bass(),
                audio.treble(),
                audio.pitch(),
                profile.has(DeviceProfile.Feature.VOLUME_CONTROL),
                profile.mixer().bass().adjustable(),
                profile.mixer().treble().adjustable(),
                profile.mixer().pitch().adjustable());
    }
}
