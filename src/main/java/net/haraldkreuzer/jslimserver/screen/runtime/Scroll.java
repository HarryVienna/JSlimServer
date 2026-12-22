package net.haraldkreuzer.jslimserver.screen.runtime;

/**
 * Moving through a list, faster the longer a button is held or the faster the knob turns (Perl: Slim::Buttons::Common
 * scroll, scroll_dynamic, scroll_resetScrollRange, scroll_calculateAcceleration, scroll_getInitialScrollParams).
 * One per level of the screen stack: Perl pushMode starts a fresh one, popMode returns to the one below.
 * <p>
 * Holding a button: after {@link #HOLD_TIME_BEFORE_SCROLL} the position moves with an acceleration that would cover
 * the estimated range of the list in {@link #TC} seconds; the range doubles each time the position runs past it.
 * The knob: its velocity sets the time for the whole list ({@link #KC}), a step is at most {@link #KMAX_SCROLL_PCT}
 * percent of the list, and it rolls over at the ends only after {@link #KROLLOVER_TIME}.
 */
public final class Scroll {

    /** Perl: $minimumVelocity — items per second, never slower */
    static final double MINIMUM_VELOCITY = 2;
    /** Perl: $holdTimeBeforeScroll — seconds a button is held before it scrolls */
    static final double HOLD_TIME_BEFORE_SCROLL = 0.300;
    /** Perl: Kc — knob speed (ticks per second) into seconds for the full list */
    static final double KC = 100;
    /** Perl: KmaxScrollPct — the largest knob step, in percent of the list */
    static final double KMAX_SCROLL_PCT = 1;
    /** Perl: KrolloverTime — seconds the knob turns against an end before it rolls over */
    static final double KROLLOVER_TIME = 0.8;
    /** Perl: Tc — seconds to finish the estimated range while a button is held */
    static final double TC = 5;

    // Perl: the variables of scroll_getInitialScrollParams
    private double estimateStart;
    private double estimateEnd;
    private double velocity;
    private double acceleration;
    private double lastHoldTime = -1;
    private double lastPosition;
    private int lastPositionReturned;
    private Double hitEndTime;
    private double time;
    private double lastTime;

    /** Perl pushMode: scroll_getInitialScrollParams($minimumVelocity, 1, 1) */
    public Scroll() {
        this(1, 1);
    }

    /** Perl: scroll_getInitialScrollParams($minimumVelocity, $listLength, $direction) */
    Scroll(int listLength, int direction) {
        estimateEnd = listLength;
        velocity = MINIMUM_VELOCITY * direction;
    }

    /**
     * Perl: scroll_dynamic($client, $direction, $listlength, $currentPosition) — the new position; a single press
     * moves by one and wraps at the ends
     */
    public int scroll(int direction, int listLength, int position, IrState ir) {
        IrState.Knob knob = ir.getKnob();
        int result = knob.event() ? knob(direction, listLength, position, knob) : held(direction, listLength, position,
                ir.holdTime());
        if (result >= listLength) result = listLength - 1;
        if (result < 0) result = 0;
        lastPositionReturned = result;
        return result;
    }

    /** A Boom knob event */
    private int knob(int direction, int listLength, int position, IrState.Knob knob) {
        int result = position;
        double deltaTime = knob.deltaTime();
        if (knob.velocity() == 0) {
            result = position + (direction > 0 ? 1 : -1);
            if (deltaTime < 2) {
                // we just changed directions, or stopped for a bit and restarted the same direction: just update the
                // start and end estimates
                if (direction > 0) {
                    estimateStart = position;
                    estimateEnd = estimateEnd - (estimateEnd - position) / 2;
                } else if (direction < 0) {
                    estimateStart = estimateStart + (position - estimateStart) / 2;
                    estimateEnd = position;
                }
                if (estimateEnd > listLength) estimateEnd = listLength;
                if (estimateStart < 0) estimateStart = 0;
            } else {
                // we just started moving
                estimateStart = 0;
                estimateEnd = listLength;
            }
            acceleration = 0;
            velocity = 0;
            hitEndTime = null;
            time = 0;
            lastTime = 0;
            if (result < 0) result = listLength;
            else if (result >= listLength) result = 0;
            return result;
        }

        // we should start accelerating now
        double timeToCompleteList = KC / knob.velocity();   // seconds per full list
        double estimatedLength = estimateEnd - estimateStart;
        time += deltaTime;
        acceleration = 2 * estimatedLength / (timeToCompleteList * timeToCompleteList);
        velocity = velocity + acceleration * deltaTime;
        double deltaX = .5 * acceleration * (time * time - lastTime * lastTime);
        double maxDeltaX = KMAX_SCROLL_PCT / 100 * listLength;
        if (Math.abs(deltaX) > maxDeltaX) deltaX = maxDeltaX * Math.signum(deltaX);
        if (deltaX < 1) deltaX = 1;
        int step = (int) deltaX;
        if (knob.velocity() < 0) step = -step;
        result = position + step;

        if (result < 0 || result > listLength - 1) {
            boolean rollover = false;
            if (hitEndTime == null) {
                hitEndTime = knob.time();
            } else if (knob.time() - hitEndTime > KROLLOVER_TIME) {
                // we hit the end before, long enough ago
                rollover = true;
                hitEndTime = null;
            }
            if (rollover) result = result < 0 ? listLength - 1 : 0;
        }
        lastTime = time;
        if (result > estimateEnd) estimateEnd = estimateEnd + (estimateEnd - estimateStart);
        if (result < estimateStart) estimateStart = estimateStart - (estimateEnd - estimateStart);
        if (estimateStart < 0) estimateStart = 0;
        if (estimateEnd > listLength) estimateEnd = listLength;
        return result;
    }

    /** A button pressed or held */
    private int held(int direction, int listLength, int position, double holdTime) {
        if (holdTime == 0) {
            // a press, before any acceleration kicks in: at an end, wrap around
            if (position == listLength - 1 && direction > 0) {
                position = -1;   // will be added to later
                estimateStart = 0;
                estimateEnd = listLength - 1;
            } else if (position == 0 && direction < 0) {
                position = listLength;   // will be subtracted from later
                estimateStart = 0;
                estimateEnd = listLength - 1;
            }
            lastHoldTime = 0;
            velocity = MINIMUM_VELOCITY * direction;
            acceleration = 0;
            int result = position + direction;
            if (direction > 0) {
                estimateStart = result;
                if (estimateEnd < estimateStart) estimateEnd = estimateStart + 1;
            } else {
                estimateEnd = result;
                if (estimateStart > estimateEnd) estimateStart = estimateEnd - 1;
            }
            resetScrollRange(result, listLength);
            lastPosition = result;
            return result;
        }
        if (holdTime < HOLD_TIME_BEFORE_SCROLL) {
            // waiting until the hold time before scrolling is exceeded
            return position;
        }
        // scrolling, after the initial timeout
        acceleration = 2.0 * (estimateEnd - estimateStart) / (TC * TC) * direction;
        double elapsed = holdTime - lastHoldTime;
        double newVelocity = acceleration * elapsed + velocity;
        double from = lastPositionReturned == position ? lastPosition : position;
        double x = 0.5 * acceleration * elapsed * elapsed + velocity * elapsed + from;
        // the floating point position keeps the acceleration right when little happens between calls
        lastPosition = x;
        int result = (int) (0.5 + x);
        resetScrollRange(result, listLength);
        velocity = newVelocity;
        lastHoldTime = holdTime;
        return result;
    }

    /** Perl: scroll_resetScrollRange — the estimated range grows by its size when the position runs past it */
    private void resetScrollRange(int position, int listLength) {
        double delta = estimateEnd - estimateStart + 1;
        if (position > estimateEnd) {
            estimateEnd = estimateEnd + delta;
            if (estimateEnd >= listLength) estimateEnd = listLength - 1;
        } else if (position < estimateStart) {
            estimateStart = estimateStart - delta;
            if (estimateStart < 0) estimateStart = 0;
        }
    }
}
