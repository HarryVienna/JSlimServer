package net.haraldkreuzer.jslimserver.plugins.spotify;

import net.haraldkreuzer.jslimserver.core.player.CommandListener;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Bidirectional transport bridge from JSlimServer (WebUI, Squeezebox buttons/IR, CLI) to Spotify Soloist.
 * Ignores commands originating from {@link PlayerCommand.Source#PLUGIN} to prevent feedback loops.
 * The volume is the player's: a change on the player is shown in the Spotify app ({@code set_volume}); Soloist's
 * own audio stays at 100 % ({@link SoloistSession#PIPEWIRE_PROPS}).
 */
@Component
@ConditionalOnPlugin(value = SpotifyPlugin.ID, enabledByDefault = SpotifyPlugin.ENABLED_BY_DEFAULT)
public class SpotifyCommandBridge implements CommandListener {

    private final SoloistManager manager;
    private final PlayerSettingsService playerSettings;

    public SpotifyCommandBridge(SoloistManager manager, PlayerSettingsService playerSettings) {
        this.manager = manager;
        this.playerSettings = playerSettings;
    }

    @Override
    public void executed(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source) {
        if (source.equals(Optional.of(PlayerCommand.Source.PLUGIN))) return;

        Optional<SoloistSession> maybeSession = manager.session(player.id());
        if (maybeSession.isEmpty()) return;
        SoloistSession session = maybeSession.get();
        String spotifyUrl = SpotifyProtocol.url(player.id());

        // Handback / explicit Spotify load / aborting a pending playUri: user (or alarm/randommix) replaced the queue,
        // cleared it, stopped, paused or powered off
        switch (command) {
            case PlayerCommand.Load load -> {
                String firstUrl = firstLoadedUrl(load).orElse(null);
                if (SpotifyUriProtocol.isSpotifyUri(firstUrl)) {
                    // Handled by SpotifyUriProtocol.overridePlayback — do not pause Soloist between playlists
                    return;
                }
                boolean cancelledPending = manager.cancelPendingPlay(player.id());
                if (spotifyUrl.equals(firstUrl)) {
                    if (!isSoloistActivePlayback(session)) session.play();
                } else if (cancelledPending || isSoloistActivePlayback(session)) {
                    session.pause();
                }
                return;
            }
            case PlayerCommand.Clear _ -> {
                if (manager.cancelPendingPlay(player.id()) || isSoloistActivePlayback(session)) session.pause();
                return;
            }
            case PlayerCommand.SetPower _ -> {
                // The core has already applied the player's PowerOnResume setting (pause/stop at power off, play or
                // not at power on); Soloist follows what the player does now. Not while another device has Spotify.
                boolean poweredOn = playerSettings.get(PlayerSettings.AREA, player.id()).power().on();
                if (!poweredOn && manager.cancelPendingPlay(player.id())) {
                    session.pause();
                    return;
                }
                if (!isPlayingSpotify(player, spotifyUrl) || !session.state().active()) return;
                boolean inPlayMode = player.playback().map(playback -> playback.isPlaying(false)).orElse(false);
                if (!poweredOn) {
                    session.pause();
                } else if (inPlayMode) {
                    session.play();
                }
                return;
            }
            case PlayerCommand.Stop _ -> {
                if (manager.cancelPendingPlay(player.id())
                        || isSoloistActivePlayback(session)
                        || (isPlayingSpotify(player, spotifyUrl) && session.state().active())) {
                    session.pause();
                }
                return;
            }
            case PlayerCommand.Pause p -> {
                if (!isPlayingSpotify(player, spotifyUrl)) {
                    if ((Boolean.TRUE.equals(p.pause()) || p.pause() == null)
                            && manager.cancelPendingPlay(player.id())) {
                        session.pause();
                    }
                    return;
                }
                manager.cancelPendingPlay(player.id());
                if (Boolean.TRUE.equals(p.pause())) {
                    session.pause();
                } else if (Boolean.FALSE.equals(p.pause())) {
                    session.play();
                } else if (player.playback().map(Playback::isPaused).orElse(false)) {
                    session.pause();
                } else {
                    session.play();
                }
                return;
            }
            default -> { }
        }

        if (!isPlayingSpotify(player, spotifyUrl)) return;

        switch (command) {
            case PlayerCommand.Play _ -> session.play();
            case PlayerCommand.SetVolume _ -> {
                // not while another device has Spotify; the volume follows when Spotify starts here again
                if (session.state().active()) {
                    session.setVolume(Math.abs(playerSettings.get(PlayerSettings.AREA, player.id()).audio().volume()));
                }
            }
            case PlayerCommand.SetShuffle _ -> {
                if (session.state().active()) {
                    boolean enabled = playerSettings.get(PlayerSettings.AREA, player.id()).playback().shuffle()
                            != PlayerSettings.Shuffle.OFF;
                    session.setShuffle(enabled);
                }
            }
            case PlayerCommand.SetRepeat _ -> {
                if (session.state().active()) {
                    PlayerSettings.Repeat repeat = playerSettings.get(PlayerSettings.AREA, player.id()).playback().repeat();
                    session.setRepeat(SoloistManager.toSoloistRepeat(repeat));
                }
            }
            case PlayerCommand.Jump j -> {
                // When Soloist is already playing/buffering, PlayerControl.jump delegates relative skips to
                // SpotifyProtocol.handleSkip. When paused (player STOPPED), forward jump/skip and resume Soloist.
                if (j.noPlay() || isSoloistActivePlayback(session)) return;
                if (j.relative() && j.index() > 0) {
                    session.skipNext();
                    session.play();
                } else if (j.relative() && j.index() < 0) {
                    session.skipPrev();
                    session.play();
                } else {
                    session.play();
                }
            }
            default -> { }
        }
    }

    private static Optional<String> firstLoadedUrl(PlayerCommand.Load load) {
        var items = load.items();
        if (items.isEmpty()) return Optional.empty();
        int index = load.start() != null && load.start() >= 0 && load.start() < items.size() ? load.start() : 0;
        return Optional.ofNullable(items.get(index).url());
    }

    private static boolean isSoloistActivePlayback(SoloistSession session) {
        ConnectTrackState st = session.state();
        return st.active()
                && (st.status() == SoloistEvent.Status.PLAYING || st.status() == SoloistEvent.Status.BUFFERING);
    }

    private static boolean isPlayingSpotify(Player player, String spotifyUrl) {
        return player.playback()
                .flatMap(Playback::currentEntry)
                .map(QueueItem::url)
                .map(spotifyUrl::equals)
                .orElse(false);
    }
}
