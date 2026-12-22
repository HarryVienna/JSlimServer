package net.haraldkreuzer.jslimserver.core.input;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.player.VolumeFades;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.slimproto.AudioInputs;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The line in of the Boom (Perl: Slim::Plugin::LineIn::Plugin, Slim::Player::Boom setLineIn, lineInOutStatus): play
 * it, switch to it, the cable going in and out, the settings that switch at once. Runs in the player's mailbox.
 */
@Component
public class LineIn {

    private static final Logger LOGGER = LoggerFactory.getLogger(LineIn.class);

    private final Players players;
    private final PlayerSettingsService settings;
    private final VolumeFades volumeFades;
    private final PlayerControl control;
    private final ApplicationEventPublisher events;
    private final Translations translations;

    public LineIn(Players players, PlayerSettingsService settings, VolumeFades volumeFades,
                  PlayerControl control, ApplicationEventPublisher events, Translations translations) {
        this.players = players;
        this.settings = settings;
        this.volumeFades = volumeFades;
        this.control = control;
        this.events = events;
        this.translations = translations;
    }

    /** Perl: Plugin::enabled($client), Boom::hasLineIn */
    public static boolean has(Player player) {
        return player.profile().has(DeviceProfile.Feature.LINE_IN);
    }

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    /**
     * Perl: Boom::setLineIn($url) — the playback reached linein:1 (overridePlayback): the volume, then the input of
     * the URL
     */
    void switchTo(PlayerId playerId, int input) {
        players.connected(playerId).filter(LineIn::has).ifPresent(player -> {
            LOGGER.info("{}: switching to line in {}", playerId, input);
            // make sure volume is set, without changing temp setting — the stored one, not what a pause fade left
            volumeFades.restoreStoredVolume(player);
            AudioInputs.setLineIn(player, settings(player), input);
        });
    }

    /**
     * Perl: LineIn::Plugin::updateLineIn (setlinein linein, the cable going in): "Now playing from / Line In" on the
     * display, linein:1 out of the queue, inserted after the current entry and jumped to
     */
    public void play(Player player) {
        String name = translations.text("LINE_IN_LINE_IN");
        LOGGER.info("{}: calling addtracks on [{}] ({})", player.id(), name, LineInProtocol.URL);
        Display.of(player).ifPresent(display -> {
            DisplayParts parts = new DisplayParts();
            parts.line = display.linesPerScreen() == 1
                    ? Arrays.asList(null, translations.text("NOW_PLAYING_FROM_DBL"))
                    : Arrays.asList(translations.text("NOW_PLAYING_FROM"), name);
            parts.overlay = Arrays.asList(null, display.symbols("notesymbol"));
            display.showBriefly(parts, 0);
        });
        PlayerId id = player.id();
        // Remove it first if it is already there
        control.execute(id, new PlayerCommand.Remove(List.of(RemoteEntry.of(LineInProtocol.URL))));
        control.execute(id, new PlayerCommand.Insert(
                List.of(new RemoteEntry(LineInProtocol.URL, name, null, 0)), PlayerCommand.Origin.ITEM));
        // Bug 11809: get the index of the inserted track
        player.playback().ifPresent(playback -> {
            for (int i = 0; i < playback.count(); i++) {
                QueueItem item = playback.item(i);
                if (item != null && LineInProtocol.URL.equals(item.url())) {
                    control.execute(id, new PlayerCommand.Jump(i, false, false));
                    return;
                }
            }
        });
    }

    /**
     * Perl: Boom::lineInOutStatus and LineIn::Plugin::_liosCallback — the player's LIOS: the new state, the
     * notifications; a cable into the line in plays it, out of it removes it from the queue
     */
    public void lios(Player player, int state) {
        boolean inBefore = player.lineInConnected();
        boolean outBefore = player.lineOutConnected();
        player.lineInOut(state);
        boolean inChanged = inBefore != player.lineInConnected();
        boolean outChanged = outBefore != player.lineOutConnected();
        events.publishEvent(new PlayerEvent.LineInOutChanged(player.id(),state, inChanged, outChanged));

        if (inChanged && has(player)) {
            LOGGER.debug("{}: Line In state changed: {}", player.id(), player.lineInConnected());
            if (player.lineInConnected()) {
                // a cable plugged in plays the line in, inserted into the queue (the queue stays)
                play(player);
            } else {
                // remove linein item from current playlist, menus etc.
                control.execute(player.id(),
                        new PlayerCommand.Remove(List.of(RemoteEntry.of(LineInProtocol.URL))));
                AudioInputs.setLineIn(player, settings(player), 0);
            }
            // Perl: Slim::Buttons::Home::updateMenu — the display's home menu with or without Line In
            events.publishEvent(new PlayerEvent.LineInPlugged(player.id(),player.lineInConnected()));
        }
        if (outChanged && settings(player).hardware().analogOut().isEmpty()) {
            // ask what out mode to use if user is plugging in for the first time — default to headphone
            settings.update(PlayerSettings.AREA, player.id(), s -> s.withHardware(
                    s.hardware().withAnalogOut(Optional.of(PlayerSettings.AnalogOut.HEADPHONES))));
            events.publishEvent(new PlayerEvent.LineOutFirstPlugged(player.id()));
        }
    }

    /**
     * Perl: Boom.pm setChange lineInAlwaysOn — on switches to the line in at once, off back to the network unless
     * the line in plays
     */
    @EventListener
    public void on(SettingsChanged.PerPlayer<PlayerSettings> change) {
        boolean on = change.after().hardware().lineInAlwaysOn();
        if (change.before().hardware().lineInAlwaysOn() == on) return;
        players.connected(change.playerId()).filter(LineIn::has).ifPresent(player -> {
            if (on) AudioInputs.setLineIn(player, change.after(), 1);
            else if (!player.playsInput()) AudioInputs.setLineIn(player, change.after(), 0);
        });
    }
}
