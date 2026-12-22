package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;

/**
 * The clock (Perl: Slim::Plugin::DateTime::Plugin, a part of the core here): the screensaver
 * "Date and Time" — date and time centered, a bell (with the time of the next alarm, if there is room) while an alarm
 * is set within a day, the bell flashing while the alarm sounds, a sleep sign while it snoozes — and the time or the
 * next alarm briefly for the button datetime.
 * <p>
 * Unlike Perl: the format prefs of plugin.datetime are the player's clock settings (PlayerSettings.ScreenSavers.Clock);
 * the prefs migrations and the web settings page are not built.
 */
@Component
public class Clock implements ScreenSaver {

    /** The setting's value and the screen's name while playing (Perl: addSaver 'SCREENSAVER.datetime') */
    public static final String SAVER = "SCREENSAVER.datetime";
    /** Perl: getDisplayName */
    public static final String NAME_TOKEN = "SCREENSAVER_DATETIME";
    /** Perl: $sbName — the name of the showBriefly with the time */
    private static final String BRIEF_NAME = NAME_TOKEN + "::showTimeOrAlarm";
    /** Perl: the alarm symbol is shown for an alarm due within this time */
    private static final Duration A_DAY = Duration.ofDays(1);
    /** Perl: _flashAlarm half a second after each drawing while the alarm sounds */
    private static final Duration FLASH = Duration.ofMillis(500);
    /** Perl: showBriefly duration 3 */
    private static final int BRIEF_MS = 3000;
    /** Perl: the brief time is shown at the power-on level, at least 4 */
    private static final int BRIEF_BRIGHTNESS = 4;

    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final AlarmClock alarmClock;
    private final Buttons buttons;
    private final Translations translations;
    private final DateFormats dateFormats;

    public Clock(PlayerSettingsService settings, PlayerMailboxes mailboxes, AlarmClock alarmClock,
                 Buttons buttons, Translations translations, DateFormats dateFormats) {
        this.translations = translations;
        this.dateFormats = dateFormats;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.alarmClock = alarmClock;
        this.buttons = buttons;
    }

    @Override
    public String id() {
        return SAVER;
    }

    @Override
    public String nameToken() {
        return NAME_TOKEN;
    }

    /** Perl: addSaver without a type — all kinds */
    @Override
    public Set<Kind> kinds() {
        return ALL;
    }

    /** The screensaver with its name: SCREENSAVER.datetime, IDLESAVER.datetime or OFF.datetime */
    @Override
    public Screen screen(Player player, String name) {
        return new Saver(player, name);
    }

    /**
     * Perl: $fontDef — the overlay (the alarm sign) in the small top line font on every graphic display, also the
     * Boom's ("standard.1", not its own "standard_n.1")
     */
    private static final Map<String, ScreenFonts> FONTS = Map.of(
            "graphic-280x16", ScreenFonts.Parts.overlay("small.1"),
            "graphic-320x32", ScreenFonts.Parts.overlay("standard.1"),
            "graphic-160x32", ScreenFonts.Parts.overlay("standard.1"));

    /** Perl: dateTimeLines($client, $flash) — date and time with the alarm sign; flash leaves out what flashes. */
    public Lines lines(Player player, boolean flash) {
        AlarmState alarm = AlarmState.of(player);
        boolean sounding = alarm != null && alarm.current().isPresent();
        Optional<AlarmSettings.Alarm> next = nextAlarmInADay(player);
        String overlay = null;
        if ((sounding || next.isPresent()) && !flash) {
            if (sounding && alarm.snoozing()) {
                overlay = symbol(player, "sleep");
            } else {
                overlay = symbol(player, "bell");
                // Include the next alarm time in the overlay if there's room
                if (!player.profile().display().narrow() && !sounding) overlay += " " + alarmTime(player, next.get());
            }
        }
        PlayerSettings.ScreenSavers.Clock clock = clockSettings(player);
        return Lines.builder()
                .center0(dateFormats.longDate(null, clock.dateFormat().orElseGet(() -> displayDateFormat(player))))
                .center1(dateFormats.time(null, clock.timeFormat().orElse(null), false))
                .overlay0(overlay)
                .fonts(FONTS)
                .transition(Transition.CUT)
                .build();
    }

    /**
     * The date format of a player without its own (Perl: the prefs migration of Plugin::DateTime): a narrow display
     * gets a long date that fits (SETUP_LONGDATEFORMAT_DEFAULT_N), any other the server's longdateFormat (null).
     * Perl stores the narrow format once with the player's prefs; here it follows the server's language.
     */
    private String displayDateFormat(Player player) {
        return player.profile().display().narrow() ? translations.text(player.profile(),
                "SETUP_LONGDATEFORMAT_DEFAULT_N") : null;
    }

    /**
     * Perl: showTimeOrAlarm — briefly the time if it isn't already shown (or there's no next alarm), else the next
     * alarm; at the power-on level, at least 4
     */
    public void showTimeOrAlarm(Player player) {
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        String mode = ScreenStack.of(player).mode();
        Optional<AlarmSettings.Alarm> next = nextAlarmInADay(player);
        int brightness = Math.max(settings(player).display().brightness().powerOn(), BRIEF_BRIGHTNESS);

        // Show time if it isn't already being displayed or it is but there's no next alarm
        if ((mode == null || !mode.endsWith(".datetime") || display.brightness() < BRIEF_BRIGHTNESS)
                && (!BRIEF_NAME.equals(display.getSbName()) || next.isEmpty())) {
            // Perl: showBriefly(dateTimeLines($client)) — date and time with the alarm sign in its font
            Lines lines = lines(player, false);
            DisplayParts parts = new DisplayParts();
            parts.center = Arrays.asList(lines.center0, lines.center1);
            parts.overlay = Arrays.asList(lines.overlay0, lines.overlay1);
            parts.fonts = lines.fonts;
            // Perl: dateTimeLines has no jive key — SqueezePlay gets the date and the time
            display.showBriefly(parts, BRIEF_MS, BRIEF_NAME, brightness);

        // display next alarm time if alarm is within the next 24h
        } else if (next.isPresent()) {
            DisplayParts parts = new DisplayParts();
            parts.center = Arrays.asList(translations.text(player.profile(), "ALARM_NEXT_ALARM"),
                    symbol(player, "bell") + " " + alarmTime(player, next.get()));
            display.showBriefly(parts, BRIEF_MS, null, brightness);
        }
    }

    /** Perl: getNextAlarm($client) if $nextAlarm->nextDue - time < 86400 — the next alarm within a day */
    private Optional<AlarmSettings.Alarm> nextAlarmInADay(Player player) {
        AlarmState state = AlarmState.of(player);
        if (state == null || state.nextDue().isEmpty()
                || !state.nextDue().get().isBefore(Instant.now().plus(A_DAY))) return Optional.empty();
        return state.next().flatMap(id -> settings.get(AlarmSettings.AREA, player.id()).alarm(id));
    }

    /**
     * Perl: timeF($nextAlarm->time % 86400, timeFormat, 1) without the seconds. Unlike Perl: Perl's timeF takes 0 for
     * now, so an alarm at midnight showed the time of now; a whole day is midnight as well
     */
    private String alarmTime(Player player, AlarmSettings.Alarm alarm) {
        long seconds = alarm.time().toSecondOfDay();
        String time = dateFormats.time(seconds == 0 ? A_DAY.toSeconds() : seconds,
                clockSettings(player).timeFormat().orElse(null), true);
        return time.replaceFirst("(\\d?\\d\\D\\d\\d)\\D\\d\\d", "$1");
    }

    private static String symbol(Player player, String name) {
        return Display.of(player).map(display -> display.symbols(name)).orElse("");
    }

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    private PlayerSettings.ScreenSavers.Clock clockSettings(Player player) {
        return settings(player).screenSavers().clock();
    }

    /** The screensaver; Perl: setScreensaverDateTimeMode, exitScreensaverDateTimeMode, %screensaverDateTimeFunctions */
    private final class Saver implements Screen {

        private final Player player;
        private final String name;
        private ScheduledFuture<?> flash;

        Saver(Player player, String name) {
            this.player = player;
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public void entered(Move how) {
            draw();
        }

        @Override
        public void left(Move how) {
            stopFlash();
        }

        /** Perl: modeUpdateInterval 1 */
        @Override
        public Duration updateInterval() {
            return Duration.ofSeconds(1);
        }

        /** Perl: screensaverDateTimelines — while the alarm sounds the sign goes off half a second later */
        @Override
        public void draw() {
            AlarmState alarm = AlarmState.of(player);
            if (alarm != null && alarm.current().isPresent()) {
                stopFlash();
                flash = mailboxes.of(player.id()).schedule(() -> {
                    flash = null;
                    Display.of(player).ifPresent(display -> display.update(lines(player, true)));
                }, FLASH);
            }
            Display.of(player).ifPresent(display -> display.update(lines(player, false)));
        }

        @Override
        public boolean button(String function) {
            int underscore = function.indexOf('_');
            String base = underscore > 0 ? function.substring(0, underscore) : function;
            String arg = underscore > 0 ? function.substring(underscore + 1) : null;
            switch (base) {
                case "done" -> {
                    ScreenStack.of(player).goBack();
                    // pass along ir code to new mode if requested
                    if ("passback".equals(arg)) buttons.resendButton(player);
                }
                case "snooze" -> {
                    // snooze if alarm is currently playing, else the time or the next alarm
                    AlarmState alarm = AlarmState.of(player);
                    if (alarm != null && alarm.current().isPresent()) alarmClock.snooze(player.id());
                    else showTimeOrAlarm(player);
                }
                default -> {
                    return false;
                }
            }
            return true;
        }

        private void stopFlash() {
            if (flash != null) flash.cancel(false);
            flash = null;
        }
    }
}
