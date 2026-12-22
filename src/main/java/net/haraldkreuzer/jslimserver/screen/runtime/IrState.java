package net.haraldkreuzer.jslimserver.screen.runtime;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteSetup;

import java.util.concurrent.ScheduledFuture;
import java.util.function.BooleanSupplier;

/**
 * The buttons of one player: its remotes, the last button and how long it is held, the knob, the pending release
 * check (Perl: the IR fields of Slim::Player::Client — ircodes, irmaps, lastirtime, lastircode, lastircodebytes,
 * lastirbutton, startirhold, irtimediff, irrepeattime, _epochirtime, knobPos, knobTime, knobSync, knobData).
 * Changed only in the player's mailbox by {@link Buttons}; volatile, as the LMS commands read it.
 * Device times are in seconds of the player's clock (1000 ticks per second).
 */
@Getter
@Setter
public final class IrState {

    private static final Player.Key<IrState> KEY = Player.Key.perPlayer("buttons", player -> new IrState());

    /** The buttons of the player: its remotes, the last button, the knob */
    public static IrState of(Player player) {
        return player.get(KEY);
    }

    /** The player's code sets and button maps (Perl: initClient) */
    private volatile RemoteSetup remote = RemoteSetup.NONE;

    /** Perl: enqueue — the estimate of the delay between the player's clock and ours, and when it was made */
    @Setter(AccessLevel.PACKAGE)
    private double refTime;
    @Setter(AccessLevel.PACKAGE)
    private double refTimeStored;

    /** Perl: lastirtime — the device time of the last code; 0 after a button command without time */
    private volatile double lastTime;
    /** Perl: lastircodebytes */
    @Setter(AccessLevel.PACKAGE)
    private volatile String lastCodeBytes = "";
    /** Perl: lastircode — the function of the last code */
    @Setter(AccessLevel.PACKAGE)
    private volatile String lastFunction = "";
    /** Perl: lastirbutton — the button with its press style, e.g. arrow_down.repeat */
    private volatile String lastButton;
    /** Perl: startirhold — the device time the button went down */
    private volatile double startHold;
    /** Perl: irtimediff — the time between the last two codes */
    @Setter(AccessLevel.PACKAGE)
    private volatile double timeDiff;
    /** Perl: irrepeattime — the repeat interval of the remote, estimated */
    @Setter(AccessLevel.PACKAGE)
    private volatile double repeatTime;
    /** Perl: _epochirtime — our time (epoch seconds) of the last button; the screensaver and the volume read it */
    private volatile double lastActivity = System.currentTimeMillis() / 1000.0;

    /**
     * Perl: knobPos, knobSync, knobTime — the absolute position of the knob (reported by the player, or set by the
     * server for a list: Transporter updateKnob), the sync of the last list the server set
     */
    private volatile Integer knobPosition;
    private volatile int knobSync;
    @Setter(AccessLevel.PACKAGE)
    private volatile long knobTime;
    /** Perl: knobData — how fast the knob turns, for scrolling lists and bars (Transporter) */
    private volatile Knob knob = Knob.NONE;

    /** Perl: forgetQueuedIR — the queued codes up to this number are dropped */
    @Getter(AccessLevel.PACKAGE)
    @Setter(AccessLevel.PACKAGE)
    private long forgottenUpTo;

    /** The pending checkRelease timer and its check (Perl: a Slim::Utils::Timers timer of checkRelease) */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private ScheduledFuture<?> releaseTimer;
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private BooleanSupplier releaseCheck;
    /** The pending fireHold timer of a front panel button */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private ScheduledFuture<?> holdTimer;

    /**
     * Perl: Slim::Hardware::IR::holdTime — how long the current button has been held down, in seconds; 0 after a
     * button command without time
     */
    public double holdTime() {
        if (lastTime == 0) return 0;
        double held = lastTime - startHold;
        if (held < 0) held += Buttons.CLOCK_WRAP;
        return held;
    }

    /**
     * Perl: knobData — _knobEvent (the last button was the knob), _velocity, _acceleration, _time, _lasttime,
     * _deltatime
     */
    public record Knob(boolean event, double velocity, double acceleration, double time, double lastTime,
                       double deltaTime) {

        public static final Knob NONE = new Knob(false, 0, 0, 0, 0, 0);
    }

    // =================================================================================================================
    // The timers, in the player's mailbox
    // =================================================================================================================

    void release(ScheduledFuture<?> timer, BooleanSupplier check) {
        cancelRelease();
        releaseTimer = timer;
        releaseCheck = check;
    }

    /** Perl: firePendingTimer — the pending check, taken off its timer; null if none is pending */
    BooleanSupplier takeRelease() {
        BooleanSupplier check = releaseCheck;
        cancelRelease();
        return check;
    }

    /** The timer of this check fired: it is no longer pending */
    boolean releaseFired(BooleanSupplier check) {
        if (releaseCheck != check) return false;
        releaseTimer = null;
        releaseCheck = null;
        return true;
    }

    void cancelRelease() {
        if (releaseTimer != null) releaseTimer.cancel(false);
        releaseTimer = null;
        releaseCheck = null;
    }

    void hold(ScheduledFuture<?> timer) {
        cancelHold();
        holdTimer = timer;
    }

    void cancelHold() {
        if (holdTimer != null) holdTimer.cancel(false);
        holdTimer = null;
    }
}
