package net.haraldkreuzer.jslimserver.screen.widget;

import java.util.Optional;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;

/**
 * A slider bar on a player's display: a value between min and max in steps, moved with up and down, faster while a
 * button is held or the knob turns, sticking at the middle (Perl: Slim::Buttons::Input::Bar, also as INPUT.Volume).
 * Made by {@link Widgets}; configured with its typed functions, then pushed on the player's screens.
 * <p>
 * What is not configured behaves like Perl: right bumps, left goes back, passback runs the last button in the screen
 * below.
 */
public final class Slider implements Screen {

    /** Perl: use constant UPDATE_DELAY => 0.05 — the screen is drawn at most this often while the value moves */
    private static final Duration UPDATE_DELAY = Duration.ofMillis(50);
    /** Perl: changePos — $rate (Hz) and $accel (Hz/sec) of a held button */
    private static final int RATE = 50;
    private static final double ACCEL = 8;
    /** Perl: knobaccelup / knobacceldown — steps per knob velocity */
    private static final double KNOB_ACCEL = .05;

    /** A move of the value: the new value, how far it moved, and the direction of the button */
    public record Change(double value, double amount, boolean up) {}

    private final Player player;
    private final String name;
    private final Buttons buttons;
    private final PlayerMailbox mailbox;

    private DoubleSupplier min = () -> 0;
    private DoubleSupplier max = () -> 100;
    private DoubleSupplier mid = () -> 0;
    private double increment = 2.5;
    private DoubleSupplier tracked;
    private Double cursor;

    private DoubleFunction<String> header = value -> "";
    private DoubleFunction<String> headerOverlay = value -> null;
    private DoubleFunction<String> overlay = value -> null;

    private Consumer<Change> onChange = change -> { };
    private BiConsumer<Double, String> onExit;
    private Consumer<String> onLeave;
    private String parentMode;
    private Screen2 screen2 = Screen2.DEFAULT;

    private List<Double> values = List.of();
    private int index;
    private double value;
    /** Shown on the display: between entered and left */
    private boolean shown;
    private boolean updatePending;

    Slider(Player player, String name, Buttons buttons, PlayerMailbox mailbox) {
        this.player = player;
        this.name = name;
        this.buttons = buttons;
        this.mailbox = mailbox;
    }

    // =================================================================================================================
    // Configuration — Perl: the mode params
    // =================================================================================================================

    /** Perl: min, max, mid (values or code refs), increment */
    public Slider range(DoubleSupplier min, DoubleSupplier max, DoubleSupplier mid, double increment) {
        this.min = min;
        this.max = max;
        this.mid = mid;
        this.increment = increment;
        return this;
    }

    /** Perl: valueRef — the value; NaN: the value of the step at {@link #index} */
    public Slider value(double value) {
        this.value = value;
        return this;
    }

    /** Perl: listIndex — the step it starts from when the value is not one of the steps */
    public Slider index(int index) {
        this.index = index;
        return this;
    }

    /** Perl: trackValueChanges — the value can change outside, the slider follows it before each move */
    public Slider tracking(DoubleSupplier value) {
        this.tracked = value;
        return this;
    }

    /** Perl: cursor — a mark at this value */
    public Slider cursor(Double cursor) {
        this.cursor = cursor;
        return this;
    }

    /** Perl: header and headerValue — the top line for the value */
    public Slider header(DoubleFunction<String> header) {
        this.header = header;
        return this;
    }

    /** Perl: the overlays of overlayRef — at the right of the header, and of the bar */
    public Slider overlays(DoubleFunction<String> header, DoubleFunction<String> bar) {
        this.headerOverlay = header;
        this.overlay = bar;
        return this;
    }

    /** Perl: onChange — after the value moved */
    public Slider onChange(Consumer<Change> onChange) {
        this.onChange = onChange;
        return this;
    }

    /** Perl: callback — all exits (right, left, passback, …) go here instead; {@link #defaultExit} is Perl's own */
    public Slider onExit(BiConsumer<Double, String> onExit) {
        this.onExit = onExit;
        return this;
    }

    /** Perl: handleLeaveMode — when another screen is pushed over the slider, with the exit type "push" */
    public Slider onLeave(Consumer<String> onLeave) {
        this.onLeave = onLeave;
        return this;
    }

    /** Perl: parentMode — the screen passback runs buttons in; default: the first screen below that is no INPUT.* */
    public Slider parentMode(String parentMode) {
        this.parentMode = parentMode;
        return this;
    }

    /** Perl: screen2 — what screen 2 of the Transporter shows while the slider is on top */
    public Slider screen2(Screen2 screen2) {
        this.screen2 = screen2;
        return this;
    }

    @Override
    public Screen2 screen2() {
        return screen2;
    }

    // =================================================================================================================
    // State
    // =================================================================================================================

    public double value() {
        return value;
    }

    public int index() {
        return index;
    }

    /** The steps from min to max (Perl: listRef) */
    public List<Double> steps() {
        return values;
    }

    public String parentMode() {
        return parentMode;
    }

    // =================================================================================================================
    // Screen
    // =================================================================================================================

    @Override
    public String name() {
        return name;
    }

    /** Perl: setMode → init (at every entry, also back from a screen above), then $client->lines */
    @Override
    public void entered(Move how) {
        if (parentMode == null) parentMode = ScreenStack.of(player).callerBelow(this);
        init();
        shown = true;
        updatePending = false;
        draw(how == Move.PUSH ? Transition.PUSH_LEFT : Transition.PUSH_RIGHT);
    }

    /**
     * Perl: init — the steps from min to max; the position of the value: its step, else the first step not below
     * it, else the step it was at (and the value becomes that step)
     */
    private void init() {
        List<Double> steps = new ArrayList<>();
        double from = min.getAsDouble();
        double to = max.getAsDouble();
        for (double v = from; v <= to; v += increment) {
            steps.add(v);
            if (increment <= 0) break;
        }
        values = List.copyOf(steps);
        if (values.isEmpty()) {
            index = 0;
            return;
        }
        if (index > values.size() - 1) index = values.size() - 1;
        while (index < 0) index += values.size();
        if (Double.isNaN(value)) value = values.get(index);
        int found = values.get(index) == value ? index : position(value);
        if (found >= 0) index = found;
        else value = values.get(index);
    }

    /** The first step not below the value; -1 if it is above all */
    private int position(double value) {
        for (int i = 0; i < values.size(); i++) {
            if (value <= values.get(i)) return i;
        }
        return -1;
    }

    /** Perl: _leaveModeHandler — a push over the slider is an exit if handleLeaveMode asks for it */
    @Override
    public void left(Move how) {
        shown = false;
        updatePending = false;
        if (how == Move.PUSH && onLeave != null) onLeave.accept("push");
    }

    /** Perl: %functions of Input::Bar */
    @Override
    public boolean button(String function) {
        switch (function) {
            // Perl: getFunction — the held arrows' up_repeat and down_repeat reach 'up' and 'down'
            case "up", "up_repeat" -> move(1);
            case "down", "down_repeat" -> move(-1);
            case "passback" -> buttons.passback(player, parentMode);
            default -> {
                if (!function.startsWith("exit")) return false;
                String arg = function.length() > "exit_".length() ? function.substring("exit_".length()) : "exit";
                exit(arg);
            }
        }
        return true;
    }

    @Override
    public void draw() {
        draw(Transition.CUT);
    }

    // =================================================================================================================
    // Moving — Perl: changePos
    // =================================================================================================================

    private void move(int dir) {
        if (values.isEmpty()) return;
        // track an intermediate change of the value
        if (tracked != null && tracked.getAsDouble() != values.get(index)) {
            int found = position(tracked.getAsDouble());
            if (found >= 0) index = found;
        }
        // not wrapping: at the ends nothing happens
        if (index == 0 && dir < 0 || index == values.size() - 1 && dir > 0) return;

        double from = min.getAsDouble();
        double to = max.getAsDouble();
        double midpoint = to != from ? (mid.getAsDouble() - from) / (to - from) * (values.size() - 1) : 0;
        IrState ir = IrState.of(player);
        if (ir.holdTime() > 0) dir *= buttons.repeatCount(player, RATE, ACCEL);

        int current = index;
        double newPosition;
        IrState.Knob knob = ir.getKnob();
        if (knob.event()) {
            // the knob: its velocity sets the step
            double deltaX = knob.velocity() * KNOB_ACCEL;
            if (deltaX > 0) deltaX = Math.max(deltaX, 1);
            else if (deltaX < 0) deltaX = Math.min(deltaX, -1);
            else deltaX = dir;
            newPosition = index + (int) deltaX;
        } else {
            newPosition = index + dir;
        }

        // make the midpoint sticky by resetting the start of the hold
        if (dir > 0 ? current < midpoint - .5 && current + dir >= midpoint - .5
                : current > midpoint + .5 && current + dir <= midpoint + .5) {
            newPosition = midpoint;
            buttons.resetHoldStart(player);
        }
        if (newPosition > values.size() - 1) newPosition = values.size() - 1;
        if (newPosition < 0) newPosition = 0;

        index = (int) newPosition;
        value = values.get(index);
        onChange.accept(new Change(value, Math.abs(value - values.get(current)), dir > 0));

        // update the screen on a timer, so that a fast knob does not draw every step
        Display.of(player).ifPresent(display -> display.setCurLines(lines(display, Transition.CUT)));
        if (!updatePending) {
            updatePending = true;
            mailbox.schedule(() -> {
                if (!updatePending) return;
                updatePending = false;
                if (shown) draw();
            }, UPDATE_DELAY);
        }
    }

    // =================================================================================================================
    // Leaving — Perl: exitInput
    // =================================================================================================================

    /** Perl: exitInput — the callback, else {@link #defaultExit} */
    public void exit(String exitType) {
        if (onExit != null) {
            onExit.accept(value(), exitType);
            if ("passback".equals(exitType)) buttons.passback(player, ScreenStack.of(player).mode());
        } else {
            defaultExit(exitType);
        }
    }

    /** Perl's own exit: right bumps, left goes back, passback goes back and runs the button there, else back */
    public void defaultExit(String exitType) {
        switch (exitType) {
            case "right" -> Display.of(player).ifPresent(Display::bumpRight);
            case "left" -> ScreenStack.of(player).popRight();
            case "passback" -> {
                ScreenStack.of(player).goBack();
                buttons.passback(player, ScreenStack.of(player).mode());
            }
            default -> ScreenStack.of(player).goBack();
        }
    }

    // =================================================================================================================
    // Drawing — Perl: lines
    // =================================================================================================================

    private void draw(Transition transition) {
        Display.of(player).ifPresent(display -> display.update(lines(display, transition)));
    }

    Lines lines(Display display, Transition transition) {
        double value = value();
        double from = min.getAsDouble();
        double to = max.getAsDouble();
        double middle = mid.getAsDouble();
        int percent = to == from ? 0 : (int) ((value - from) * 100 / (to - from));
        Integer mark = cursor == null ? null : to == from ? 0 : (int) ((cursor - from) * 100 / (to - from));
        // TODO Perl: $client->linesPerScreen() == 1 (the single line display, barOnDouble)

        Lines.Builder lines = Lines.builder().line0(header.apply(value)).overlay0(headerOverlay.apply(value))
                .overlay1(overlay.apply(value)).transition(transition);
        if (middle == 0 && cursor == null) {
            // optimised case - use fast simpleSliderBar which produces a bitmap
            Optional<byte[]> bits = display.simpleSliderBar(display.displayWidth(), percent, 1);
            if (bits.isPresent()) return lines.bits(bits.get()).build();
        }
        return lines.line1(display.sliderBar(display.displayWidth(), percent,
                to == from ? 0 : (middle - from) / (to - from) * 100, true, false, mark)).build();
    }
}
