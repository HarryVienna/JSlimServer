package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.PlayerTitles;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * The alarm on the player's display (Perl: Slim::Utils::Alarm sound, snooze, stopSnooze and stop — their showBriefly —
 * and push/popAlarmScreensaver): follows the events of core.alarm AlarmClock, in the player's mailbox.
 */
@Component
public class AlarmScreens {

    /** Perl: $SHOW_BRIEFLY_DUR */
    private static final Duration BRIEF = Duration.ofSeconds(3);
    /** Perl: the long-lasting notification of what the alarm plays, unless its screensaver shows */
    private static final Duration NOW_PLAYING = Duration.ofSeconds(30);
    /** Perl: "allow a slight delay for things to load up" */
    private static final Duration LOAD_DELAY = Duration.ofSeconds(2);

    private final Players players;
    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final ScreenSavers screenSavers;
    private final LibraryCatalog catalog;
    private final PlayerTitles titles;
    private final Translations translations;
    private final MediaUrls mediaUrls;
    private final AlarmSounds sounds;

    public AlarmScreens(Players players, PlayerSettingsService settings, PlayerMailboxes mailboxes,
                        ScreenSavers screenSavers, LibraryCatalog catalog, PlayerTitles titles,
                        Translations translations, MediaUrls mediaUrls, AlarmSounds sounds) {
        this.titles = titles;
        this.sounds = sounds;
        this.translations = translations;
        this.mediaUrls = mediaUrls;
        this.players = players;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.screenSavers = screenSavers;
        this.catalog = catalog;
    }

    /**
     * Perl: sound — the alarm screensaver, then after a slight delay what plays now. Unlike Perl, the message is left
     * out if the alarm was stopped or snoozed in the meantime: it would cover their message.
     */
    @EventListener
    public void on(PlayerEvent.AlarmSounded event) {
        players.of(event.playerId()).ifPresent(player -> {
            screenSavers.showAlarmSaver(player);
            Optional<String> url = settings.get(AlarmSettings.AREA, player.id()).alarm(event.alarmId())
                    .flatMap(AlarmSettings.Alarm::playlist);
            mailboxes.of(player.id()).schedule(() -> {
                AlarmState state = AlarmState.of(player);
                if (!state.current().equals(Optional.of(event.alarmId())) || state.snoozing()) return;
                // Show a long-lasting notification unless we've already pushed into an alarm screensaver
                String saver = settings.get(PlayerSettings.AREA, player.id()).screenSavers().alarm();
                Duration duration = Objects.equals(ScreenStack.of(player).mode(), saver) ? BRIEF : NOW_PLAYING;
                String line2 = url.map(u -> title(player, u)).orElseGet(() -> translations.text(player.profile(),
                        "CURRENT_PLAYLIST"));
                brief(player, DisplayParts.ofPhysicalOnly(translations.text(player.profile(), "ALARM_NOW_PLAYING"),
                        line2), duration);
            }, LOAD_DELAY);
        });
    }

    /** Perl: snooze — the message, the alarm screensaver */
    @EventListener
    public void on(PlayerEvent.AlarmSnoozed event) {
        players.of(event.playerId()).ifPresent(player -> {
            brief(player, DisplayParts.ofPhysicalOnly(translations.text(player.profile(), "ALARM_SNOOZE")), BRIEF);
            screenSavers.showAlarmSaver(player);
        });
    }

    /** Perl: stopSnooze — the message */
    @EventListener
    public void on(PlayerEvent.AlarmSnoozeEnded event) {
        players.of(event.playerId()).ifPresent(player ->
                brief(player, DisplayParts.ofPhysicalOnly(translations.text(player.profile(), "ALARM_SNOOZE_ENDED")),
                        BRIEF));
    }

    /** Perl: stop — out of the alarm screensaver, the message */
    @EventListener
    public void on(PlayerEvent.AlarmEnded event) {
        players.of(event.playerId()).ifPresent(player -> {
            screenSavers.hideAlarmSaver(player);
            brief(player, DisplayParts.ofPhysicalOnly(translations.text(player.profile(), "ALARM_STOPPED")), BRIEF);
        });
    }

    /**
     * Perl: the name the url was registered with ($alarmPlaylists: the sounds the alarm menu offers), else
     * Slim::Music::Info::standardTitle($client, $url) — the track or playlist with that url as the player shows it
     */
    private String title(Player player, String url) {
        Optional<AlarmSounds.Sound> sound = sounds.find(url);
        if (sound.isPresent()) return sound.get().title();
        Track track = catalog.trackByUrl(url).orElse(null);
        return track != null ? titles.standardTitle(player.id(), track) : mediaUrls.plainTitle(url, null);
    }

    private static void brief(Player player, DisplayParts parts, Duration duration) {
        Display.of(player).ifPresent(display -> display.showBriefly(parts, (int) duration.toMillis()));
    }
}
