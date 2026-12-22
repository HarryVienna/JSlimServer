package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.OptionalDouble;

/**
 * Fades the volume of a player up or down on the server (Perl: Slim::Player::Player fade_volume, _fadeVolumeUpdate).
 * Every 50 ms the player gets a temporary volume ({@link Player#tempVolume()}, not stored
 * in the settings, Perl: $client->volume($vol, 1)) computed from the time since the start, so late timers do not slow
 * the fade down. A change of the stored volume (the user) ends the fade at once. Everything runs in the player's
 * mailbox.
 * <p>
 * Unlike Perl: Perl fades a muted player up to its absolute volume (audible while muted); here a muted player stays
 * silent. Without sync, the callback is not delayed to the end time of the fade (Perl: "so it occurs at approx same
 * time as other synced players").
 */
@Component
public class VolumeFades {

    private static final Logger LOGGER = LoggerFactory.getLogger(VolumeFades.class);

    /** Perl: $int — interval between volume updates */
    static final Duration INTERVAL = Duration.ofMillis(50);

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final PlayerSettingsService settings;
    private final DeviceVolume device;

    public VolumeFades(Players players, PlayerMailboxes mailboxes, PlayerSettingsService settings,
                       DeviceVolume device) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.settings = settings;
        this.device = device;
    }

    /**
     * Perl: fade_volume($fade, $callback) — fades up from 0 to the stored volume (seconds positive) or down from the
     * current volume to 0 (negative); a running fade is replaced (its callback is not called, Perl: killHighTimers).
     *
     * @param done called once at the end of the fade, or when the user changes the volume; may be null
     */
    public void fade(Player player, double seconds, Runnable done) {
        player.cancelVolumeFade();

        double stored = audibleVolume(player);
        // start from current position if still ramping up
        double current = player.tempVolume().orElse(stored);
        double volume = seconds < 0 && current < stored ? current : stored;
        double rate = volume != 0 && seconds != 0 ? volume / seconds : 0;
        // Perl: SqueezePlay::fade_volume — "SP does local audio control for mute/pause/unpause so don't do fade in/out"
        if (Math.abs(seconds) <= 1 && player.profile().has(DeviceProfile.Feature.LOCAL_AUDIO_CONTROL)) rate = 0;

        VolumeFade fade = new VolumeFade(seconds > 0 ? 0 : volume, seconds > 0 ? volume : 0, now(), rate, done);
        LOGGER.debug("{}: fade over {}s from {} to {}", player.id(), seconds, fade.startVolume, fade.endVolume);
        player.volumeFade(fade);
        update(player, fade);
    }

    /** Perl: $client->volume(0, 1) — silent until a fade brings the volume up; ends a running fade without callback */
    public void silence(Player player) {
        player.cancelVolumeFade();
        player.tempVolume(0.0);
        device.sendVolume(player.id());
    }

    /** Ends a running fade and the temporary volume: the stored volume holds again (without the callback) */
    public void reset(Player player) {
        player.cancelVolumeFade();
        if (player.tempVolume().isPresent()) {
            player.tempVolume(null);
            device.sendVolume(player.id());
        }
    }

    /**
     * Perl: Boom::setLineIn, Transporter::setDigitalInput — $client->volume(abs(pref volume), defined tempVolume):
     * the device gets the stored volume, whatever a fade left behind (a pause fades down to 0 and keeps it). Ends a
     * running fade without the callback. Unlike {@link #reset}, it always sends: an input plays without the stream
     * start that would send the volume. A muted player stays silent (unlike Perl, see above).
     */
    public void restoreStoredVolume(Player player) {
        player.cancelVolumeFade();
        player.tempVolume(null);
        device.sendVolume(player.id());
    }

    /**
     * Perl: _fadeVolumeUpdate — "If the user manually changed the volume, stop fading"; and Client::volume — a
     * stored volume forgets any temporary one. The device gets the stored volume from its {@link DeviceVolume}.
     */
    @EventListener
    public void onSettings(SettingsChanged.PerPlayer<PlayerSettings> change) {
        if (change.before().audio().volume() == change.after().audio().volume()) return;
        PlayerId id = change.playerId();
        mailboxes.of(id).run(() -> players.of(id).ifPresent(player -> {
            VolumeFade fade = player.volumeFade();
            player.cancelVolumeFade();
            player.tempVolume(null);
            if (fade != null) {
                LOGGER.debug("{}: volume changed, fade stopped", id);
                if (fade.done != null) fade.done.run();
            }
        }));
    }

    /** Perl: _fadeVolumeUpdate — one step: the volume after the time since the start, or the end of the fade */
    void update(Player player, VolumeFade fade) {
        if (player.volumeFade() != fade) return;
        OptionalDouble volume = fade.volumeAt(now());

        if (volume.isEmpty()) {
            // reached end of fade - set final volume; at the stored volume nothing is temporary any more
            player.volumeFade(null);
            player.tempVolume(fade.endVolume == settings.get(PlayerSettings.AREA, player.id()).audio().volume() ? null : fade.endVolume);
            device.sendVolume(player.id());
            if (fade.done != null) fade.done.run();
        } else {
            player.tempVolume(volume.getAsDouble());
            device.sendVolume(player.id());
            fade.timer = mailboxes.of(player.id()).schedule(() -> update(player, fade), INTERVAL);
        }
    }

    /** The stored volume a fade goes up to or down from; a muted player stays silent */
    private double audibleVolume(Player player) {
        PlayerSettings now = settings.get(PlayerSettings.AREA, player.id());
        return now.playback().muted() ? 0 : Math.abs(now.audio().volume());
    }

    private static double now() {
        return System.currentTimeMillis() / 1000.0;
    }
}
