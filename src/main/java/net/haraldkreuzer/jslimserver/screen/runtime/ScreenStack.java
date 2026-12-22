package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ShownScreen;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Supplier;

/**
 * The screens of a player, the shown one on top (Perl: Slim::Buttons::Common pushMode,
 * popMode, setMode, pushModeLeft, popModeRight and the periodic updates). Changed in the player's mailbox; the
 * display and the buttons read it as their {@link ScreenHost}.
 */
public final class ScreenStack implements ScreenHost, ShownScreen, AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(ScreenStack.class);

    private static final Player.Key<ScreenStack> KEY =
            Player.Key.perPlayer("screens", player -> new ScreenStack(() -> Display.of(player)));

    /** The screens of the player, the shown one on top */
    public static ScreenStack of(Player player) {
        return player.get(KEY);
    }

    private final Supplier<Optional<Display>> display;
    /** Top first; concurrent, as the display and the LMS queries read the shown screen */
    private final ConcurrentLinkedDeque<Screen> stack = new ConcurrentLinkedDeque<>();

    /** The mailbox of the player, for the periodic updates; set at the HELO */
    private volatile PlayerMailbox mailbox;
    /** The screen the periodic update is for, and its timer */
    private Screen updating;
    private ScheduledFuture<?> update;

    /** Perl: $client->browseCache via modeName — the id of the entry a list showed last, by the name of the list */
    private final Map<String, String> remembered = new ConcurrentHashMap<>();


    /**
     * Perl: modeParam screen2active — what screen 2 of the Transporter shows while a screen is on top: Now Playing,
     * updated every second, or the screen's own; nothing (no entry) if it shows neither
     */
    enum Screen2Active { PERIODIC, OWN }
    private final Map<Screen, Screen2Active> screen2 = Collections.synchronizedMap(new IdentityHashMap<>());
    /** Perl: lines2periodic — set at the HELO */
    private volatile Screen2Source screen2Source = Screen2Source.NONE;

    public ScreenStack(Supplier<Optional<Display>> display) {
        this.display = display;
    }

    /** What screen 2 of the Transporter shows by itself (Perl: lines2periodic, set by the display's init) */
    public void screen2Source(Screen2Source source) {
        this.screen2Source = source;
    }

    /** The player's mailbox runs the periodic updates */
    public void mailbox(PlayerMailbox mailbox) {
        this.mailbox = mailbox;
    }

    /** The player's mailbox, empty in tests that did not attach one */
    public Optional<PlayerMailbox> mailbox() {
        return Optional.ofNullable(mailbox);
    }

    // =================================================================================================================
    // The stack
    // =================================================================================================================

    /**
     * Perl: pushMode — the shown screen is left, the new one entered; false (and not pushed) if entering it fails
     */
    public boolean push(Screen screen) {
        Screen old = stack.peekFirst();
        return push(screen, old != null ? screen2.get(old) : null);
    }

    /** Perl: pushMode — with what screen 2 showed before (Perl: $oldscreen2) */
    private boolean push(Screen screen, Screen2Active before) {
        Screen old = stack.peekFirst();
        if (old != null) {
            old.left(Screen.Move.PUSH);
            stopUpdates();
        }
        // a running animation would hide the new screen
        display.get().ifPresent(Display::killAnimation);
        stack.push(screen);
        if (hasScreen2()) {
            // Perl: periodic if the screen has no screen 2 of its own and it shows text, inherit the one before
            Screen2Active active = switch (screen.screen2()) {
                case DEFAULT -> screen2Source.showsText() ? Screen2Active.PERIODIC : null;
                case INHERIT -> before;
                case OWN -> Screen2Active.OWN;
            };
            if (active != null) screen2.put(screen, active);
            withScreen2(before, active);
        }
        try {
            screen.entered(Screen.Move.PUSH);
        } catch (RuntimeException e) {
            LOGGER.error("entering screen '{}' failed, it is not pushed", screen.name(), e);
            stack.remove(screen);
            screen2.remove(screen);
            return false;
        }
        display.get().ifPresent(Display::drawPendingScreen2);
        // Perl: startPeriodicUpdates($client) — of the mode on top now: entering may have pushed another one (home
        // pushes its list)
        startUpdates(stack.peekFirst());
        return true;
    }

    /**
     * The shown screen is left and removed; the one below is not entered. A screen that goes back uses goBack (Perl:
     * popMode enters the mode below again).
     */
    public Optional<Screen> pop() {
        Screen top = stack.pollFirst();
        if (top == null) {
            LOGGER.warn("pop: no screen");
            return Optional.empty();
        }
        top.left(Screen.Move.POP);
        screen2.remove(top);
        stopUpdates();
        return Optional.of(top);
    }

    /**
     * Perl: popMode of the block mode — "avoid running setMode again when leaving block mode": the screen below is
     * not entered again, its periodic updates go on
     */
    public Optional<Screen> leave() {
        Optional<Screen> left = pop();
        Screen now = stack.peekFirst();
        if (now != null) startUpdates(now);
        return left;
    }

    /**
     * Perl: popMode, and popModeRight without the transition — back to the screen below, which is entered again; screen 2 as it
     * was for it, periodic again if it shows text now (or no longer), cleared if no longer needed
     */
    public Optional<Screen> goBack() {
        Screen top = stack.peekFirst();
        Screen2Active before = top != null ? screen2.get(top) : null;
        pop();
        Screen now = stack.peekFirst();
        if (now == null) return Optional.empty();
        if (hasScreen2()) {
            Screen2Active active = screen2.get(now);
            if (screen2Source.showsText()) {
                if (active == null) active = Screen2Active.PERIODIC;
            } else if (active == Screen2Active.PERIODIC) {
                active = null;
            }
            if (active != null) screen2.put(now, active);
            else screen2.remove(now);
            withScreen2(before, active);
        }
        now.entered(Screen.Move.POP);
        display.get().ifPresent(Display::drawPendingScreen2);
        startUpdates(stack.peekFirst());
        return Optional.of(now);
    }

    /**
     * Perl: pushpopScreen2 (and popMode's update({ screen2 => {} })) — Now Playing on screen 2 if it becomes
     * periodic, an empty screen 2 if it is no longer needed; it goes with the screen's next lines
     */
    private void withScreen2(Screen2Active before, Screen2Active now) {
        if (now == Screen2Active.PERIODIC && before != Screen2Active.PERIODIC) {
            display.get().ifPresent(d -> d.screen2WithNextUpdate(screen2Source.lines()));
        } else if (before != null && now == null) {
            display.get().ifPresent(d -> d.screen2WithNextUpdate(Lines.empty()));
        }
    }

    private boolean hasScreen2() {
        return display.get().map(Display::hasScreen2).orElse(false);
    }

    /**
     * Perl: updateScreen2Mode — after the visualizer mode changed: the shown screen gets Now Playing on screen 2 if it
     * shows text now and the screen has none; else a periodic screen 2 ends, and screen 2 is cleared
     */
    public void updateScreen2Mode() {
        Screen top = stack.peekFirst();
        if (top == null || !hasScreen2()) return;
        Screen2Active active = screen2.get(top);
        if (screen2Source.showsText()) {
            if (active == null) {
                screen2.put(top, Screen2Active.PERIODIC);
                // Perl: startPeriodicUpdates — the first update at once (time + 0.05 without an interval)
                startUpdates(top, FIRST_SCREEN2_UPDATE);
            }
        } else if (active != null) {
            if (active == Screen2Active.PERIODIC) screen2.remove(top);
            display.get().ifPresent(d -> d.updateScreen2(Lines.empty(), false));
        }
    }

    /**
     * Perl: suppressStatus and msgOnScreen2 — screen 2 of the Transporter shows Now Playing every second, so a status
     * message of the playback is not shown on screen 1
     */
    public boolean screen2ShowsNowPlaying() {
        Screen top = stack.peekFirst();
        return top != null && hasScreen2() && screen2.get(top) == Screen2Active.PERIODIC;
    }

    /** Perl: popModeRight */
    public Optional<Screen> popRight() {
        display.get().ifPresent(Display::killAnimation);
        return goBack();
    }

    /** Perl: setMode — the stack is emptied, the screen is the only one */
    public boolean set(Screen screen) {
        Screen top = stack.peekFirst();
        Screen2Active before = top != null ? screen2.get(top) : null;
        while (!stack.isEmpty()) pop();
        return push(screen, before);
    }

    /** The shown screen */
    public Optional<Screen> top() {
        return Optional.ofNullable(stack.peekFirst());
    }

    @Override
    public void close() {
        stopUpdates();
        stack.clear();
        screen2.clear();
        remembered.clear();
    }

    /** The id of the entry a list remembers under its name (Perl: modeName) */
    public void remember(String list, String id) {
        remembered.put(list, id);
    }

    /** The id of the entry remembered under the name of the list */
    public Optional<String> remembered(String list) {
        return Optional.ofNullable(remembered.get(list));
    }

    /**
     * The screen a widget's passback runs buttons in: the first one below it that is no INPUT.* widget (Perl: my $i =
     * -2; while ($client->modeStack->[$i] =~ /^INPUT./) { $i--; }). A widget held by another screen (the port's
     * translators) is not on the stack itself; it counts as the shown one.
     */
    public String callerBelow(Screen screen) {
        List<Screen> screens = all();
        String below = null;
        for (int i = Math.max(screens.indexOf(screen), 0) + 1; i < screens.size(); i++) {
            below = screens.get(i).name();
            if (!below.startsWith("INPUT.")) break;
        }
        return below;
    }

    /** All screens, the shown one first */
    public List<Screen> all() {
        return List.copyOf(stack);
    }

    // =================================================================================================================
    // ScreenHost
    // =================================================================================================================

    @Override
    public String mode() {
        Screen top = stack.peekFirst();
        return top != null ? top.name() : null;
    }

    @Override
    public Optional<String> callerMode() {
        Iterator<Screen> screens = stack.iterator();
        if (!screens.hasNext()) return Optional.empty();
        screens.next();
        return screens.hasNext() ? Optional.of(screens.next().name()) : Optional.empty();
    }

    /** The function in the topmost screen of that name; false if it has none (Buttons then runs the common ones) */
    @Override
    public boolean execute(String mode, String function) {
        if (mode != null) {
            for (Screen screen : stack) {
                if (screen.name().equals(mode)) {
                    if (screen.button(function)) return true;
                    break;
                }
            }
        }
        return false;
    }

    @Override
    public void refresh() {
        Screen top = stack.peekFirst();
        if (top != null) top.draw();
    }

    // =================================================================================================================
    // Perl: startPeriodicUpdates, stopPeriodicUpdates — in the player's mailbox
    // =================================================================================================================

    /** Perl: startPeriodicUpdates — the screen's interval, and every second for a periodic screen 2 */
    private void startUpdates(Screen screen) {
        startUpdates(screen, null);
    }

    /** ... with the first update after {@code first} (null: after the interval) */
    private void startUpdates(Screen screen, Duration first) {
        stopUpdates();
        if (mailbox == null) return;
        if (screen.updateInterval().isZero() && screen2.get(screen) != Screen2Active.PERIODIC) return;
        updating = screen;
        scheduleUpdate(screen, first);
    }

    /** Perl: the screen 2 of every second */
    private static final Duration SCREEN2_INTERVAL = Duration.ofSeconds(1);
    /** Perl: startPeriodicUpdates — Time::HiRes::time() + ($interval || 0.05) */
    private static final Duration FIRST_SCREEN2_UPDATE = Duration.ofMillis(50);

    private void scheduleUpdate(Screen screen) {
        scheduleUpdate(screen, null);
    }

    private void scheduleUpdate(Screen screen, Duration first) {
        Duration interval = first != null ? first
                : screen.updateInterval().isZero() ? SCREEN2_INTERVAL : screen.updateInterval();
        update = mailbox.schedule(() -> {
            // only while it is still the shown screen with its updates
            if (updating != screen || stack.peekFirst() != screen) return;
            Display shown = display.get().orElse(null);
            try {
                // Perl: _periodicUpdate — not while an animation or a showBriefly holds the display (updateMode)
                if (!screen.updateInterval().isZero() && (shown == null || shown.getUpdateMode() == 0)) screen.draw();
            } catch (RuntimeException e) {
                LOGGER.error("periodic update of '{}' failed", screen.name(), e);
            }
            try {
                // Perl: screen 2 also while an animation or a brief message holds screen 1 only (screen2updateOK)
                if (screen2.get(screen) == Screen2Active.PERIODIC && shown != null
                        && (shown.getUpdateMode() == 0 || Boolean.TRUE.equals(shown.getScreen2updateOK()))) {
                    shown.updateScreen2(screen2Source.lines(), true);
                }
            } catch (RuntimeException e) {
                LOGGER.error("periodic update of screen 2 failed", e);
            }
            // drawing may have changed the screen, which then has its own updates
            if (updating == screen) scheduleUpdate(screen);
        }, interval);
    }

    /**
     * Perl: syncPeriodicUpdates($client, $time) — if the periodic updates run, the next one after {@code after} (the
     * elapsed time of a new song shows at once)
     */
    public void syncUpdates(Duration after) {
        Screen screen = updating;
        if (screen == null || update == null) return;
        update.cancel(false);
        scheduleUpdate(screen, after);
    }

    private void stopUpdates() {
        updating = null;
        if (update != null) update.cancel(false);
        update = null;
    }
}
