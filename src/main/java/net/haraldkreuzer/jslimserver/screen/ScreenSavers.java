package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayActivity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.regex.Pattern;

import static net.haraldkreuzer.jslimserver.screen.ScreenSaverCatalog.NOSAVER;
import static net.haraldkreuzer.jslimserver.screen.ScreenSaverCatalog.PLAYLIST;

/**
 * The screensavers of the players with a display (Perl: Slim::Buttons::ScreenSaver; the savers there are in
 * {@link ScreenSaverCatalog}): the idle time after the last button (which dims the display, core.slimproto
 * DeviceSettings), the screensaver of the state — playing (screensaver), stopped (idlesaver),
 * off (offsaver), an alarm sounding (alarmsaver) — and the wakeup by a button.
 * <p>
 * Perl checks every second; here the occasions that change something check: idle begins, power off (PowerScreens),
 * playback starts or stops, a screensaver setting changes — and a check that has to wait (alarm, block, animation)
 * looks again a second later. The timers run in the player's mailbox and live in its {@link ScreenStack}.
 */
@Component
public class ScreenSavers implements DisplayActivity, Buttons.ScreenWakeup {

    private static final Logger LOGGER = LoggerFactory.getLogger(ScreenSavers.class);

    /** Perl: the mode of 'Now Playing (jump back)', also the default when a saver is not found */
    static final String JUMP_BACK = "screensaver";
    /** Perl: $mode =~ /^screensaver|^SCREENSAVER|^IDLESAVER/ — a screensaver is shown */
    private static final Pattern SAVER_MODE = Pattern.compile("^(screensaver|SCREENSAVER|IDLESAVER)");
    /** Perl: showCommand, mode =~ /screensaver/i — the screensaver a message leaves: not the one of idle or of off */
    private static final Pattern MESSAGE_LEAVES = Pattern.compile("screensaver", Pattern.CASE_INSENSITIVE);
    /** The mode names of a saver while off */
    private static final String OFF_SAVER = "OFF.";
    /** Perl: the mode names of a saver while stopped and while off */
    private static final Pattern SAVER_PREFIX = Pattern.compile("^(IDLESAVER|OFF)\\.");
    /** Perl: the item of the home menu the playlist saver puts Now Playing under (Home::jump) */
    private static final String HOME_NOW_PLAYING = "NOW_PLAYING";
    /** Perl: the screensaver checks again a second later */
    private static final Duration RETRY = Duration.ofSeconds(1);

    private final ScreenSaverCatalog savers;
    private final Players players;
    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;
    private final NowPlaying nowPlaying;
    private final HomeScreens homeScreens;
    private final PlayerControl control;

    public ScreenSavers(ScreenSaverCatalog savers, Players players, PlayerSettingsService settings,
                        PlayerMailboxes mailboxes, ApplicationEventPublisher events, NowPlaying nowPlaying,
                        PlayerControl control, HomeScreens homeScreens) {
        this.savers = savers;
        this.players = players;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.events = events;
        this.nowPlaying = nowPlaying;
        this.homeScreens = homeScreens;
        this.control = control;
    }

    @Override
    public void wakeup(Player player) {
        wakeup(player, null);
    }

    // =================================================================================================================
    // Into the screensavers (Perl: ScreenSaver::screenSaver, the part after the brightness)
    // =================================================================================================================

    /**
     * Perl: ScreenSaver::screenSaver — puts up the screensaver of the state: after the idle time the one for playing
     * (screensaver) or for stopped (idlesaver), at once the one for off (offsaver); takes a shown one down when another
     * one applies. Nothing while the alarm's screensaver is shown, the display inhibits it, in the block mode, or with
     * nosaver while on.
     */
    public void check(Player player) {
        if (player.profile().display() == DeviceProfile.Display.NONE) return;
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        ScreenStack screens = ScreenStack.of(player);
        PlayerSettings now = settings(player);
        PlayerSettings.ScreenSavers prefs = now.screenSavers();
        boolean on = now.power().on();
        boolean playing = playing(player);
        String mode = screens.mode();

        String saver = playing ? prefs.playing() : prefs.stopped();
        // mode when in screensaver, not always same as $saver
        String savermode = PLAYLIST.equals(saver) ? JUMP_BACK : saver;
        if (!playing) savermode = savermode.replaceFirst("^SCREENSAVER\\.", "IDLESAVER.");

        boolean alarmSaverActive = sounding(player) && Objects.equals(mode, prefs.alarm());

        // Unlike Perl, also when the saver is now none: "no screensaver" takes the shown one down
        if (!alarmSaverActive && mode != null && SAVER_MODE.matcher(mode).find() && !mode.equals(savermode)
                && (valid(savermode) || NOSAVER.equals(saver))) {
            // the screensaver has changed - take the old one down
            screens.goBack();
            mode = screens.mode();
        }

        if (alarmSaverActive || display.inhibitSaver() || BlockScreen.NAME.equals(mode)) {
            // stay in current mode, look again in a second (Perl: every second)
            retry(player);

        } else if (NOSAVER.equals(saver) && on) {
            // do nothing - stay in current mode

        } else if (on && player.idle() && ((!savermode.equals(mode) && valid(savermode))
                // in case the saver is 'now playing' and we're browsing another song
                || (NowPlaying.NAME.equals(mode) && !nowPlaying.showingNowPlaying(player))
                // just in case it falls into default, we dont want recursive pushModes
                || (!JUMP_BACK.equals(mode) && !valid(savermode)))) {

            if (PLAYLIST.equals(saver)) {
                if (NowPlaying.NAME.equals(mode)) {
                    // set playlist to playing song
                    nowPlaying.browseIndex(player, player.playback().map(Playback::playingSongIndex).orElse(0));
                } else {
                    // clear mode stack and set mode to playlist
                    homeScreens.show(player, HOME_NOW_PLAYING);
                    screens.push(nowPlaying.screen(player));
                }
                // cover playlist mode with screensaver mode so we get screensaver button functions
                screens.push(screen(player, JUMP_BACK));
            } else if (valid(savermode)) {
                screens.push(screen(player, savermode));
            } else {
                LOGGER.warn("Mode [{}] not found, using default", savermode);
                screens.push(screen(player, JUMP_BACK));
            }

        } else if (!on) {
            String offmode = prefs.off().replaceFirst("^SCREENSAVER\\.", "OFF.");
            if (offmode.equals(mode)) return;
            // Unlike Perl, a changed saver for off replaces the one shown, "no screensaver" takes it down
            if (mode != null && mode.startsWith(OFF_SAVER)) {
                screens.goBack();
                mode = screens.mode();
            }
            if (NOSAVER.equals(offmode)) return;
            if (valid(offmode)) {
                screens.push(screen(player, offmode));
            } else {
                LOGGER.warn("Mode [{}] not found, using default", offmode);
                if (!PowerScreens.OFF.equals(mode)) screens.set(new OffScreen(player, control));
            }
        }
    }

    /** Perl: Slim::Utils::Alarm pushAlarmScreensaver — the alarm's screensaver (alarmsaver), if it has one */
    public void showAlarmSaver(Player player) {
        if (player.profile().display() == DeviceProfile.Display.NONE || Display.of(player).isEmpty()) return;
        String saver = settings(player).screenSavers().alarm();
        LOGGER.debug("Attempting to push into alarm screensaver: {}. Current mode: {}", saver, ScreenStack.of(player).mode());
        if (valid(saver) && !saver.equals(ScreenStack.of(player).mode())) ScreenStack.of(player).push(screen(player, saver));
    }

    /** Perl: Slim::Utils::Alarm popAlarmScreensaver — the alarm's screensaver down, if it is shown */
    public void hideAlarmSaver(Player player) {
        if (Objects.equals(ScreenStack.of(player).mode(), settings(player).screenSavers().alarm())) ScreenStack.of(player).goBack();
    }

    /**
     * Perl: Commands showCommand — a message of a client leaves the screensaver shown while playing or stopped; it
     * comes back by itself (the screensaver check). The one of idle and the one of off stay.
     */
    public void leaveForMessage(Player player) {
        String mode = ScreenStack.of(player).mode();
        if (mode != null && MESSAGE_LEAVES.matcher(mode).find()) ScreenStack.of(player).goBack();
    }

    /** Perl: the screensaver of playing and of stopped differ — the shown one changes, or one starts while idle */
    @EventListener
    public void on(PlayerEvent.PlaybackStateChanged change) {
        players.of(change.playerId()).filter(player -> player.idle() || showingSaver(player)).ifPresent(this::check);
    }

    /**
     * Perl: ScreenSaver::screenSaver compares the timeout with the last key and reads the screensavers every second —
     * a new timeout counts now, a changed screensaver replaces the one shown or for off
     */
    @EventListener
    public void on(SettingsChanged.PerPlayer<PlayerSettings> change) {
        PlayerSettings.ScreenSavers before = change.before().screenSavers();
        PlayerSettings.ScreenSavers after = change.after().screenSavers();
        if (before.equals(after)) return;
        players.of(change.playerId()).ifPresent(player -> {
            if (!before.timeout().equals(after.timeout())) {
                if (after.timeout().isZero() && player.idle()) idle(player, false);
                scheduleIdleCheck(player);
            }
            if (player.idle() || showingSaver(player) || !change.after().power().on()) check(player);
        });
    }

    /** Perl: validMode — a screensaver of that mode name exists */
    private boolean valid(String mode) {
        return JUMP_BACK.equals(mode) || saverOf(mode).isPresent();
    }

    private Optional<ScreenSaver> saverOf(String mode) {
        if (JUMP_BACK.equals(mode)) return savers.get(JUMP_BACK);
        return savers.get(SAVER_PREFIX.matcher(mode).replaceFirst("SCREENSAVER.")).filter(ScreenSaver::shows);
    }

    private Screen screen(Player player, String mode) {
        return saverOf(mode).orElseThrow().screen(player, mode);
    }

    private static boolean showingSaver(Player player) {
        String mode = ScreenStack.of(player).mode();
        return mode != null && SAVER_MODE.matcher(mode).find();
    }

    private static boolean sounding(Player player) {
        return AlarmState.of(player).current().isPresent();
    }

    /** Perl: Source::playmode eq 'play' — also while it buffers to play */
    private static boolean playing(Player player) {
        return player.playback().map(playback -> playback.isPlaying() || playback.isBuffering()).orElse(false);
    }

    private void retry(Player player) {
        Timers timers = Timers.of(player);
        cancel(timers.saverRetry);
        timers.saverRetry = mailboxes.of(player.id()).schedule(() -> {
            timers.saverRetry = null;
            check(player);
        }, RETRY);
    }

    /** The screensaver's timers of a player: the idle check at the timeout, a check that waits a second */
    private static final class Timers implements AutoCloseable {
        private static final Player.Key<Timers> KEY =
                Player.Key.perPlayer("screensaver timers", player -> new Timers());

        ScheduledFuture<?> idleCheck;
        ScheduledFuture<?> saverRetry;

        static Timers of(Player player) {
            return player.get(KEY);
        }

        @Override
        public void close() {
            cancel(idleCheck);
            idleCheck = null;
            cancel(saverRetry);
            saverRetry = null;
        }
    }

    // =================================================================================================================
    // Idle: the display dims and the screensaver starts. The level goes
    // to the device with the settings and the IdleChanged event (core.slimproto DeviceSettings).
    // =================================================================================================================

    /**
     * Perl: ScreenSaver::wakeup — a button (not brightness, not dead; none for the display command) counts as
     * activity, ends idle and restores the level of the state; a button on a player that is on with a dark display
     * sets level 1. The idle check starts again from now.
     */
    public void wakeup(Player player, String button) {
        if (button != null && (button.contains("brightness") || button.equals("dead"))) return;
        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0);
        if (player.idle()) idle(player, false);
        cancel(Timers.of(player).saverRetry);
        Timers.of(player).saverRetry = null;
        if (player.profile().display() == DeviceProfile.Display.NONE) return;
        PlayerSettings now = settings(player);
        if (button != null && now.power().on() && now.display().brightness().powerOn() == 0) {
            settings.update(PlayerSettings.AREA, player.id(),
                    s -> s.withDisplay(s.display().withBrightness(s.display().brightness().withPowerOn(1))));
        }
        // Bug 2293: jump to now playing index if we were showing the current song before the screensaver kicked in
        if (nowPlaying.showingNowPlaying(player) || player.playback().map(Playback::count).orElse(0) < 1)
            nowPlaying.jump(player, null);
        scheduleIdleCheck(player);
    }

    /** Perl: Squeezebox::reconnect — (re)connecting counts as activity */
    public void connected(Player player) {
        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0);
        if (player.idle()) idle(player, false);
        scheduleIdleCheck(player);
    }

    /** The check at the last button plus the timeout, in the player's mailbox; none for a timeout of 0 */
    private void scheduleIdleCheck(Player player) {
        Timers timers = Timers.of(player);
        cancel(timers.idleCheck);
        timers.idleCheck = null;
        Duration timeout = settings(player).screenSavers().timeout();
        if (timeout.isZero()) return;
        scheduleIdleCheck(player, Duration.ofMillis(Math.max(0, rest(player, timeout))));
    }

    private void scheduleIdleCheck(Player player, Duration delay) {
        Timers.of(player).idleCheck = mailboxes.of(player.id()).schedule(() -> checkIdle(player), delay);
    }

    /**
     * Perl: ScreenSaver::screenSaver — idle once the last button is older than the timeout, but not in the block mode
     * nor while a showBriefly runs (animateState 5; Perl looks again every second); then the screensaver
     */
    private void checkIdle(Player player) {
        Timers.of(player).idleCheck = null;
        Duration timeout = settings(player).screenSavers().timeout();
        if (timeout.isZero() || player.idle()) return;
        boolean brief = Display.of(player).map(Display::showingBriefly).orElse(false);
        if (rest(player, timeout) > 0) {
            scheduleIdleCheck(player);
        } else if (BlockScreen.NAME.equals(ScreenStack.of(player).mode()) || brief) {
            scheduleIdleCheck(player, RETRY);
        } else {
            idle(player, true);
            check(player);
        }
    }

    /** Milliseconds until the timeout after the last button */
    private static long rest(Player player, Duration timeout) {
        return (long) (IrState.of(player).getLastActivity() * 1000) + timeout.toMillis() - System.currentTimeMillis();
    }

    private void idle(Player player, boolean idle) {
        player.idle(idle);
        events.publishEvent(new PlayerEvent.IdleChanged(player.id(), idle));
    }

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    private static void cancel(ScheduledFuture<?> timer) {
        if (timer != null) timer.cancel(false);
    }
}
