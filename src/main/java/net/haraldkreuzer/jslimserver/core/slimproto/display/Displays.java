package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.font.Fonts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.function.Function;
import java.util.function.IntSupplier;

/**
 * Gives each player the display of its device at the HELO (Perl: Slim::Player::Squeezebox reconnect — the display
 * class of the player, a new one if the device changed).
 */
@Component
public class Displays {

    private static final Logger LOGGER = LoggerFactory.getLogger(Displays.class);

    private final Players players;
    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;
    private final Translations translations;
    /** Perl: Slim::Display::Lib::Fonts::loadFonts — once for all displays */
    private final Fonts fonts = Fonts.fromClasspath();

    public Displays(Players players, PlayerSettingsService settings, PlayerMailboxes mailboxes,
                    ApplicationEventPublisher events, Translations translations) {
        this.players = players;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.events = events;
        this.translations = translations;
    }

    /**
     * A disconnected player's display stops what it animates: a scrolling line, a pending update. Unlike Perl, whose
     * timers run on until the player is forgotten (forgetDisplay) while sendFrame drops their frames.
     */
    @EventListener
    public void on(PlayerEvent.Disconnected event) {
        mailboxes.of(event.playerId()).post(() -> players.of(event.playerId()).flatMap(Display::of)
                .ifPresent(Display::killAnimation));
    }

    /**
     * Perl: $client->display->notifyLevel($level) — which display changes the player reports to the subscribers of
     * displaystatus (0: none, 1: showbriefly). The level is read in the player's mailbox, when the task runs: at once
     * if the mailbox runs now, else queued, the caller does not wait. Whoever changed what the level depends on calls
     * this afterwards; the last task sees the last change, so the order of the calls does not matter.
     */
    public void refreshNotifyLevel(PlayerId id, IntSupplier level) {
        PlayerMailbox mailbox = mailboxes.of(id);
        Runnable task = () -> players.of(id).flatMap(Display::of)
                .ifPresent(display -> display.setNotifyLevel(level.getAsInt()));
        if (mailbox.isCurrent()) task.run();
        else mailbox.post(task);
    }

    /** The display of the player's device, kept over reconnects of the same device; in the player's mailbox */
    public Display attach(Player player) {
        Function<DisplayContext, Display> kind = kind(player.profile().display());
        DisplayContext context = new DisplayContext(player, () -> settings.get(PlayerSettings.AREA, player.id()),
                mailboxes.of(player.id()), events::publishEvent, fonts, translations);
        Display display = Display.of(player).orElse(null);
        Display fresh = kind.apply(context);
        if (display == null || display.getClass() != fresh.getClass()) {
            if (display != null) {
                LOGGER.info("{}: change display to {}", player.id(), fresh.getClass().getSimpleName());
                display.forgetDisplay();
            }
            Display.attach(player, fresh);
            display = fresh;
        } else {
            // Perl: Squeezebox::reconnect — $client->display->resetDisplay(): the device shows nothing of before
            display.resetDisplay();
        }
        return display;
    }

    /** Perl: the display class of each player class */
    private static Function<DisplayContext, Display> kind(DeviceProfile.Display display) {
        return switch (display) {
            case NONE -> NoDisplay::new;
            case TEXT -> TextDisplay::new;
            case SQUEEZEBOX_G -> SqueezeboxGDisplay::new;
            case SQUEEZEBOX2 -> Squeezebox2Display::new;
            case BOOM -> BoomDisplay::new;
            case TRANSPORTER -> TransporterDisplay::new;
        };
    }
}
