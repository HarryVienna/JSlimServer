package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BiConsumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/**
 * Entering a time of day, seconds past midnight, on a player's display: hours, minutes and (with a 12 hour clock)
 * am/pm, each changed with up and down or with the number keys (Perl: Slim::Buttons::Input::Time). The time format
 * is the server's (core.i18n.DateFormats). Made by {@link Widgets}; configured, then pushed on the player's screens.
 * <p>
 * What is not configured behaves like Perl: leaving it (left at the hours, right after the last field) goes back.
 */
public final class TimeInput implements Screen {

    private final Player player;
    private final String name;
    private final Buttons buttons;
    private final PlayerMailbox mailbox;
    private final Supplier<Duration> letterTimeout;
    private final Scroll scroll = new Scroll();

    private Supplier<String> header = () -> "Enter Time:";
    private long value;
    private int cursor;
    private LongConsumer onChange = time -> { };
    private BiConsumer<Long, String> onExit;
    private String parentMode;
    /** Shown on the display: between entered and left (Perl: update only while the mode is INPUT.Time) */
    private boolean shown;

    /** Perl: $client->lastLetterDigit, lastLetterTime — the first digit of a number being entered */
    private String letterDigit = "";
    private boolean letterOpen;
    private ScheduledFuture<?> nextChar;
    private final DateFormats dateFormats;

    TimeInput(Player player, String name, Buttons buttons, PlayerMailbox mailbox, Supplier<Duration> letterTimeout,
              DateFormats dateFormats) {
        this.dateFormats = dateFormats;
        this.player = player;
        this.name = name;
        this.buttons = buttons;
        this.mailbox = mailbox;
        this.letterTimeout = letterTimeout;
    }

    // =================================================================================================================
    // Configuration — Perl: the mode params
    // =================================================================================================================

    /** Perl: header (default 'Enter Time:') */
    public TimeInput header(Supplier<String> header) {
        this.header = header;
        return this;
    }

    /** Perl: valueRef — seconds past midnight */
    public TimeInput value(long value) {
        this.value = value;
        return this;
    }

    /** Perl: cursorPos — 0 hours, 1 minutes, 2 am/pm (or the arrow), 3 the arrow */
    public TimeInput cursor(int cursor) {
        this.cursor = cursor;
        return this;
    }

    /** Perl: onChange */
    public TimeInput onChange(LongConsumer onChange) {
        this.onChange = onChange;
        return this;
    }

    /** Perl: callback — the exits (left, right, …) go here instead; {@link #defaultExit} is Perl's own */
    public TimeInput onExit(BiConsumer<Long, String> onExit) {
        this.onExit = onExit;
        return this;
    }

    /** Perl: parentMode — the screen passback runs buttons in; default: the first screen below that is no INPUT.* */
    public TimeInput parentMode(String parentMode) {
        this.parentMode = parentMode;
        return this;
    }

    // =================================================================================================================
    // State
    // =================================================================================================================

    public long value() {
        return value;
    }

    public int cursor() {
        return cursor;
    }

    public String parentMode() {
        return parentMode;
    }

    private long[] hoursMinutes() {
        DateFormats.SplitTime split = dateFormats.splitTime(value, false);
        return new long[]{split.hours(), split.minutes()};
    }

    // =================================================================================================================
    // Screen
    // =================================================================================================================

    @Override
    public String name() {
        return name;
    }

    /** Perl: setMode → init, $client->lines */
    @Override
    public void entered(Move how) {
        if (parentMode == null) parentMode = ScreenStack.of(player).callerBelow(this);
        shown = true;
        draw(how == Move.PUSH ? Transition.PUSH_LEFT : Transition.PUSH_RIGHT);
    }

    /**
     * The open digit is closed: it stays in its column, the next digit starts anew there (a timer firing while hidden
     * would move the cursor, or leave the input at the last column)
     */
    @Override
    public void left(Move how) {
        shown = false;
        cancelNextChar();
        closeLetter();
    }

    /** Perl: %functions of Input::Time */
    @Override
    public boolean button(String function) {
        int underscore = function.indexOf('_');
        String base = underscore > 0 ? function.substring(0, underscore) : function;
        String arg = underscore > 0 ? function.substring(underscore + 1) : null;
        switch (base) {
            case "up" -> scroll(1);
            case "down" -> scroll(-1);
            case "left" -> moveCursor(-1);
            case "right" -> moveCursor(1);
            case "cursor" -> {
                // Perl: my $increment = $functarg =~ m/_(\d+)$/ — the match in scalar context is 1 or ''
                int increment = 1;
                if (arg != null && arg.toLowerCase(Locale.ROOT).startsWith("left")) increment = -increment;
                moveCursor(increment);
            }
            case "numberLetter" -> {
                if (arg == null || !arg.matches("[0-9]")) return false;
                numberButton(Integer.parseInt(arg));
            }
            case "exit" -> exit(arg != null && !arg.isEmpty() ? arg : "exit");
            case "passback" -> buttons.passback(player, parentMode);
            default -> {
                // TODO Perl: 'knob' — scroll by the knob position minus the time digit at the cursor
                return false;
            }
        }
        return true;
    }

    @Override
    public void draw() {
        draw(Transition.CUT);
    }

    // =================================================================================================================
    // Perl: moveCursor, scroll, scrollTime, numberButton, nextChar
    // =================================================================================================================

    /** Perl: moveCursor — left at the hours and right after the last column leave */
    private void moveCursor(int increment) {
        if (increment == 0) increment = 1;
        int oldPos = cursor;
        int newPos = oldPos + increment;
        if (newPos < 0) {
            newPos = 0;
            if (oldPos == 0) {
                exit("left");
                return;
            }
        }
        if (newPos > (dateFormats.hasAmPm() ? 3 : 2)) {
            exit("right");
            return;
        }
        cursor = newPos;
        draw();
    }

    /** Perl: scroll — the column at the cursor up or down (not on the arrow) */
    private void scroll(int dir) {
        boolean ampm = dateFormats.hasAmPm();
        if (ampm && cursor == 3 || !ampm && cursor == 2) return;
        long old = value;
        scrollTime(dir);
        if (value == old) return;
        onChange.accept(value);
        draw();
    }

    /**
     * Perl: scrollTime — the hours in 24 hour steps also with a 12 hour clock (12am through 11pm), the minutes, or
     * am/pm as hours ±12 (bug 12756)
     */
    private void scrollTime(int dir) {
        long[] hm = hoursMinutes();
        long h = hm[0];
        long m = hm[1];
        if (cursor == 0) {
            h = scroll.scroll(dir, 24, (int) h, IrState.of(player));
        } else if (cursor == 1) {
            m = scroll.scroll(dir, 60, (int) m, IrState.of(player));
        } else if (cursor == 2 && dateFormats.hasAmPm()) {
            int p = h > 11 ? 1 : 0;
            int newP = scroll.scroll(dir, 2, p, IrState.of(player));
            if (p != newP) h = Math.floorMod(h + (p != 0 ? 12 : -12), 24);
        }
        value = DateFormats.hourMinToTime(h, m, null);
    }

    /** Perl: numberButton — times entered with the number keys, two digits per column */
    private void numberButton(int digit) {
        DateFormats.TimeDigits digits = dateFormats.timeDigits(value);
        long h0 = Long.parseLong(digits.h0());
        long h1 = Long.parseLong(digits.h1());
        long m0 = Long.parseLong(digits.m0());
        long m1 = Long.parseLong(digits.m1());
        boolean ampm = digits.amPm() != null;
        Boolean pm = ampm ? "PM".equals(digits.amPm()) : null;

        // nothing on the right arrow
        if (cursor == 2 && !ampm || cursor > 3) return;

        boolean changed = false;
        Integer passOn = null;
        if (cursor == 0) {
            if (letterOpen) {
                // entering the 2nd digit of an already started number
                h0 = Long.parseLong(letterDigit);
                int maxDigit = h0 == 0 ? 10 : h0 == 1 ? (ampm ? 3 : 10) : h0 == 2 ? 4 : 0;
                if (digit < maxDigit) {
                    h1 = digit;
                    changed = true;
                } else {
                    // ignore the digit for this position and pass it on to the next position
                    h1 = h0;
                    h0 = 0;
                    passOn = digit;
                }
                cancelNextChar();
                closeLetter();
                moveCursor(1);
            } else if (!ampm || digit != 0) {
                // first digit of a new number
                h0 = 0;
                h1 = digit;
                // move on immediately if the digit couldn't go in the h0 slot
                if (ampm && digit > 1 || digit > 2) {
                    changed = true;
                    moveCursor(1);
                } else {
                    openLetter(digit, this::nextChar);
                }
            } else {
                // 0 in 12h mode: a quick way to enter a single digit hour (e.g. 08); if the timeout comes first,
                // nothing happened
                openLetter(digit, this::closeLetter);
            }
        } else if (cursor == 1) {
            if (letterOpen) {
                m0 = Long.parseLong(letterDigit);
                m1 = digit;
                changed = true;
                cancelNextChar();
                closeLetter();
                moveCursor(1);
            } else {
                m0 = 0;
                m1 = digit;
                if (digit > 5) {
                    changed = true;
                    moveCursor(1);
                } else {
                    openLetter(digit, this::nextChar);
                }
            }
        } else if (cursor == 2) {
            // 2 for AM, 7 for PM (the letter keys of A and P)
            if (digit == 2 || digit == 7) {
                pm = digit == 7;
                changed = true;
                moveCursor(1);
            }
        }

        value = DateFormats.timeDigitsToTime(h0, h1, m0, m1, pm);
        if (changed) onChange.accept(value);
        draw();
        if (passOn != null) numberButton(passOn);
    }

    /** Perl: lastLetterDigit/lastLetterTime set, and the timer of nextChar */
    private void openLetter(int digit, Runnable whenTimedOut) {
        letterOpen = true;
        letterDigit = String.valueOf(digit);
        cancelNextChar();
        nextChar = mailbox.schedule(() -> {
            nextChar = null;
            whenTimedOut.run();
        }, letterTimeout.get());
    }

    private void closeLetter() {
        letterOpen = false;
        letterDigit = "";
    }

    /** Perl: nextChar — the timer expired: the single digit stands, on to the next column */
    private void nextChar() {
        closeLetter();
        moveCursor(1);
        onChange.accept(value);
    }

    private void cancelNextChar() {
        if (nextChar != null) nextChar.cancel(false);
        nextChar = null;
    }

    // =================================================================================================================
    // Leaving — Perl: exitInput
    // =================================================================================================================

    /** Perl: exitInput — the callback, else back */
    public void exit(String exitType) {
        cancelNextChar();
        if (onExit != null) onExit.accept(value, exitType);
        else defaultExit(exitType);
    }

    /** Perl's own exit: popMode and update — back to the screen below */
    public void defaultExit(String exitType) {
        ScreenStack.of(player).goBack();
    }

    // =================================================================================================================
    // Drawing — Perl: lines, timeString
    // =================================================================================================================

    private void draw(Transition transition) {
        if (!shown) return;
        Display.of(player).ifPresent(display -> display.update(lines(display, transition)));
    }

    Lines lines(Display display, Transition transition) {
        DateFormats.TimeDigits d = dateFormats.timeDigits(value);
        return new Lines(header.get(), null, timeString(display, d.h0(), d.h1(), d.m0(), d.m1(), d.amPm()), null,
                transition);
    }

    /** Perl: timeString — the time with the cursor symbol before the column being changed, and an arrow at the end */
    private String timeString(Display display, String h0, String h1, String m0, String m1, String p) {
        String cs = display.symbols("cursorpos");
        String time = (Long.parseLong(h0) == 0 && p != null ? "" : h0) + (cursor == 0 ? cs : "") + h1 + ":" + m0
                + (cursor == 1 ? cs : "") + m1;
        if (p != null) time += cursor == 2 ? " " + p.charAt(0) + cs + p.substring(1) : " " + p;
        if (cursor == 2 && p == null || cursor == 3) time += display.symbols("rightarrow");
        return time;
    }
}
