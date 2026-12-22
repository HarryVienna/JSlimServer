package net.haraldkreuzer.jslimserver.core.player;

import java.util.LinkedHashMap;
import java.util.Map;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.function.UnaryOperator;
import java.util.function.Function;

/**
 * The settings of each player — every {@link SettingsArea.PerPlayer} bean: the core's and those of the plugins. They
 * are opened when the player says hello, because their defaults depend on its device, and changed only in the
 * player's mailbox.
 * <p>
 * The tone controls of the {@link PlayerSettings} stay within the ranges of the device's mixer: a change beyond them is refused (Perl: the validator of bass and treble in
 * Client.pm), a stored value beyond them gets the device's default when the settings are opened: it was set for
 * another device (or by the old Java defaults, bass and treble 50 at the Boom), not chosen for this one.
 */
@Component
public class PlayerSettingsService {

    private final SettingsStore store;
    private final PlayerMailboxes mailboxes;
    private final ObjectProvider<SettingsArea.PerPlayer<?>> areas;
    private final Players players;
    private final Logger log = LoggerFactory.getLogger(PlayerSettingsService.class);

    public PlayerSettingsService(SettingsStore store, PlayerMailboxes mailboxes,
                                 ObjectProvider<SettingsArea.PerPlayer<?>> areas, Players players) {
        this.store = store;
        this.mailboxes = mailboxes;
        this.areas = areas;
        this.players = players;
    }

    /**
     * Perl: Slim::Player::Client initPrefs — at the player's HELO: loads each area over the defaults of its device
     * (core.player.Players). A second call keeps what is loaded.
     */
    public void open(PlayerId player) {
        mailboxes.of(player).run(() -> {
            DeviceProfile device = device(player);
            areas.orderedStream().forEach(area -> open(area, player, device));
        });
    }

    /** The device the player said hello with */
    public DeviceProfile device(PlayerId player) {
        return players.of(player).map(Player::profile)
                .orElseThrow(() -> new IllegalStateException("settings of " + player + ": no HELO yet"));
    }

    /** A value from the time of another device, or written by hand, gets the device's default. */
    private void fitToDevice(PlayerId player, DeviceProfile device) {
        PlayerSettings settings = store.get(PlayerSettings.AREA, player);
        PlayerSettings.Audio fitted = settings.audio().withinRange(device.mixer(),
                PlayerSettings.defaults(device).audio());
        if (fitted.equals(settings.audio())) return;
        log.warn("Settings of {}: tone controls {}/{}/{}/{} (bass/treble/pitch/XL) beyond the range of the {}, set to {}/{}/{}/{}",
                player, settings.audio().bass(), settings.audio().treble(), settings.audio().pitch(),
                settings.audio().stereoXl(), device.model(), fitted.bass(), fitted.treble(), fitted.pitch(),
                fitted.stereoXl());
        store.update(PlayerSettings.AREA, player, s -> s.withAudio(fitted));
    }

    private <T extends Record> void open(SettingsArea.PerPlayer<T> area, PlayerId player, DeviceProfile device) {
        store.open(area, player, device);
        if (area.equals(PlayerSettings.AREA)) fitToDevice(player, device);
    }

    /** Free from any thread: the settings are immutable. */
    public <T extends Record> T get(SettingsArea.PerPlayer<T> area, PlayerId player) {
        return store.get(area, player);
    }

    /** Changes the settings in the player's mailbox; the new value, or the old one if nothing changed. */
    public <T extends Record> T update(SettingsArea.PerPlayer<T> area, PlayerId player, UnaryOperator<T> change) {
        return tryUpdate(area, player, s -> new SettingsValues.Outcome.Valid<>(change.apply(s))).orElseThrow();
    }

    /**
     * Changes the settings in the player's mailbox with a change that may be refused (the values of a client), computed
     * on the settings as they are then (SettingsStore tryUpdate).
     */
    public <T extends Record> SettingsValues.Outcome<T> tryUpdate(SettingsArea.PerPlayer<T> area, PlayerId player,
                                                                Function<T, SettingsValues.Outcome<T>> change) {
        Function<T, SettingsValues.Outcome<T>> checked = area.equals(PlayerSettings.AREA) ? s -> {
            SettingsValues.Outcome<T> outcome = change.apply(s);
            if (outcome instanceof SettingsValues.Outcome.Valid<T>(T after)) {
                Map<String, SettingsValues.Problem> beyond = beyondRange((PlayerSettings) after, device(player).mixer());
                if (!beyond.isEmpty()) return new SettingsValues.Outcome.Invalid<>(beyond);
            }
            return outcome;
        } : change;
        return mailboxes.of(player).call(() -> store.tryUpdate(area, player, checked));
    }

    /** the tone controls beyond the range of the device, at the key of their field, with the limit they pass */
    private static Map<String, SettingsValues.Problem> beyondRange(PlayerSettings settings, DeviceProfile.Mixer mixer) {
        Map<String, SettingsValues.Problem> beyond = new LinkedHashMap<>();
        for (MixerControl control : MixerControl.values()) {
            DeviceProfile.Range range = mixer.range(control);
            int value = settings.audio().mixer(control);
            if (value < range.min())
                beyond.put(PlayerSettings.Audio.key(control), SettingsValues.Problem.of(SettingsValues.MIN, range.min()));
            else if (value > range.max())
                beyond.put(PlayerSettings.Audio.key(control), SettingsValues.Problem.of(SettingsValues.MAX, range.max()));
        }
        return beyond;
    }

    /** Perl: client forget — the player's settings and their files go. */
    public void forget(PlayerId player) {
        store.forget(player);
    }
}
