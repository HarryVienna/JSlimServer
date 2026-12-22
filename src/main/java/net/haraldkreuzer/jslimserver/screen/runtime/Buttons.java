package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.ButtonInput;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The buttons of the players: the codes of the remotes, the front panels and the knob become button functions of the
 * screen shown — with repeat, hold, single and double press and release (Perl: Slim::Hardware::IR). All in the
 * player's mailbox; the state is the player's {@link IrState}, the screens its {@link ScreenHost}.
 * <p>
 * Unlike Perl, the device's codes do not go through the LMS commands ir and button (no client subscribes to them);
 * those commands are entries from outside (control ButtonRequests).
 */
@Component
public class Buttons implements ButtonInput {

    /** Hook invoked on user button activity to wake screensavers without coupling {@code Buttons} to them. */
    @FunctionalInterface
    public interface ScreenWakeup {
        void wakeup(Player player, String function);
    }

    /** Global fallback handler for functions not handled by the active screen. */
    @FunctionalInterface
    public interface FallbackButtons {
        boolean run(Player player, String function);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(Buttons.class);

    /** Perl: $client->ticspersec — 1000 for every player since the SLIMP3 */
    static final double TICKS_PER_SECOND = 1000.0;
    /** The player's clock runs over after 2^32 ticks */
    static final double CLOCK_WRAP = 0xFFFFFFFFL / TICKS_PER_SECOND;

    // Perl: Slim::Hardware::IR — the times in seconds
    private static final double IR_MINTIME = 0.140;
    private static final double IR_HOLDTIME = 0.9;
    private static final double IR_SINGLETIME = 0.256;
    private static final double MAX_IR_QUEUE_TIME = 3.0;

    private static final Pattern FRONT_PANEL = Pattern.compile("(.*?)\\.(up|down)$");
    private static final Pattern MODE_CLASS = Pattern.compile("^(.+)\\..+");

    private final RemoteFiles remoteFiles;
    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<ScreenWakeup> wakeupProvider;
    private final ObjectProvider<FallbackButtons> fallbackProvider;
    private final ScreenWakeup directWakeup;
    private final FallbackButtons directFallback;

    /** Numbers the queued codes, so that forgetQueued drops the ones before it (Perl: @irQueue) */
    private final AtomicLong queued = new AtomicLong();

    @Autowired
    public Buttons(RemoteFiles remoteFiles, PlayerSettingsService settings, PlayerMailboxes mailboxes,
                   ApplicationEventPublisher events, ObjectProvider<ScreenWakeup> wakeupProvider,
                   ObjectProvider<FallbackButtons> fallbackProvider) {
        this.remoteFiles = remoteFiles;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.events = events;
        this.wakeupProvider = wakeupProvider;
        this.fallbackProvider = fallbackProvider;
        this.directWakeup = null;
        this.directFallback = null;
    }

    /** Convenience constructor for unit tests without a Spring container. */
    public Buttons(RemoteFiles remoteFiles, PlayerSettingsService settings, PlayerMailboxes mailboxes,
                   ApplicationEventPublisher events, ScreenWakeup wakeup, FallbackButtons fallback) {
        this.remoteFiles = remoteFiles;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.events = events;
        this.wakeupProvider = null;
        this.fallbackProvider = null;
        this.directWakeup = wakeup;
        this.directFallback = fallback;
    }

    @Override
    public void pressButton(Player player, String button, Double time, boolean orFunction, boolean recordLastButton) {
        if (recordLastButton) IrState.of(player).setLastButton(button);
        press(player, button, time, null, orFunction);
    }

    /** Perl: initClient — the remotes of the player, at each connect (its settings are open then) */
    public void connected(Player player) {
        IrState.of(player).setRemote(remoteFiles.of(settings.get(PlayerSettings.AREA, player.id()).remote()));
    }

    // =================================================================================================================
    // From the device
    // =================================================================================================================

    /** Perl: _ir_handler, _button_handler — the frames IR and BUTN */
    public void received(Player player, ClientFrame frame) {
        switch (frame) {
            case ClientFrame.Ir ir -> enqueue(player, ir.code(), ir.time());
            case ClientFrame.Button button -> enqueue(player, button.code(), button.time());
            case ClientFrame.Knob knob -> knob(player, knob);
            default -> throw new IllegalArgumentException("not a button frame: " + frame.op());
        }
    }

    /**
     * Perl: enqueue — the time of the press is estimated from the player's clock plus the smallest delay seen, so
     * that codes queued behind a busy server or network can be recognised as stale
     */
    private void enqueue(Player player, String codeBytes, long clientTime) {
        IrState ir = IrState.of(player);
        double irTime = clientTime / TICKS_PER_SECOND;
        double now = now();
        // assumes most IR interaction lasts < 60 s, the estimate starts anew after that (clock adjustments)
        double offset = now - irTime;
        if (offset < ir.getRefTime() || offset - ir.getRefTime() + Math.abs(now - ir.getRefTimeStored()) > 60) {
            ir.setRefTime(offset);
            ir.setRefTimeStored(now);
        }
        double estTime = irTime + ir.getRefTime();
        long number = queued.incrementAndGet();
        // Perl: push @irQueue, processed by IR::idle — here the player's mailbox is the queue
        mailboxes.of(player.id()).post(() -> processQueued(player, codeBytes, irTime, estTime, number));
    }

    /** Perl: idle — one queued code */
    private void processQueued(Player player, String codeBytes, double irTime, double estTime, long number) {
        if (number <= IrState.of(player).getForgottenUpTo()) return;
        if (now() - estTime < MAX_IR_QUEUE_TIME) {
            processIr(player, codeBytes, irTime);
        } else {
            forgetQueued(player);
            LOGGER.info("{}: discarded stale IR", player.id());
        }
    }

    /** Perl: forgetQueuedIR — the queued codes of the player and its release check */
    private void forgetQueued(Player player) {
        IrState.of(player).setForgottenUpTo(queued.get());
        IrState.of(player).cancelRelease();
    }

    /** Perl: _knob_handler — the absolute position of a Transporter's knob; stale events have another sync */
    private void knob(Player player, ClientFrame.Knob knob) {
        IrState ir = IrState.of(player);
        if (ir.getKnobSync() != knob.sync()) {
            LOGGER.info("{}: stale KNOB sync: position={} (old={}) time={} sync={}", player.id(), knob.position(),
                    ir.getKnobPosition(), knob.time(), knob.sync());
            return;
        }
        LOGGER.debug("{}: knob position {} (old {}) time {}", player.id(), knob.position(), ir.getKnobPosition(),
                knob.time());
        ir.setKnobPosition(knob.position());
        ir.setKnobTime(knob.time());
        resetHoldStart(player);
        press(player, "knob", (double) knob.time(), null, true);
        player.send(DeviceFrames.knobAck());
    }

    // =================================================================================================================
    // Perl: processIR — a code of the remote, the front panel or the Boom's knob
    // =================================================================================================================

    /** Perl: processIR; also the LMS command ir */
    public void processIr(Player player, String codeBytes, double irTime) {
        IrState ir = IrState.of(player);
        if ("00000000".equals(codeBytes)) {
            LOGGER.debug("Ignoring spurious null repeat code.");
            return;
        }
        // lookup the bytes, if we don't know them no point in continuing
        String code = ir.getRemote().button(codeBytes).orElse(null);
        if (code == null) {
            events.publishEvent(new PlayerEvent.UnknownIr(player.id(),codeBytes, irTime));
            return;
        }

        double timeDiff = irTime - ir.getLastTime();
        if (timeDiff < 0) timeDiff += CLOCK_WRAP;

        Matcher frontPanel = FRONT_PANEL.matcher(code);
        boolean isFrontPanel = frontPanel.matches();
        if (!isFrontPanel && timeDiff < IR_MINTIME && !codeBytes.equals(ir.getLastCodeBytes())) {
            // received oddball code in middle of repeat sequence, drop it
            LOGGER.warn("{}: received {} while expecting {}, dropping code", player.id(), codeBytes,
                    ir.getLastCodeBytes());
            return;
        }
        if (timeDiff == 0) {
            LOGGER.warn("{}: received duplicate IR timestamp {} - ignoring", player.id(), irTime);
            return;
        }

        ir.setTimeDiff(timeDiff);
        ir.setLastTime(irTime);
        boolean isKnob = code.startsWith("knob");
        if (!isKnob) {
            // any button other than the knob resets the knob state
            IrState.Knob k = ir.getKnob();
            ir.setKnob(new IrState.Knob(false, 0, 0, k.time(), k.lastTime(), k.deltaTime()));
        }
        LOGGER.debug("{}: IR {} at {}", player.id(), codeBytes, irTime);

        if (isFrontPanel) {
            String dir = frontPanel.group(2);
            if ("down".equals(dir) && codeBytes.equals(ir.getLastCodeBytes())) dir = "repeat";
            ir.setLastCodeBytes(codeBytes);
            ir.setRepeatTime(0);
            processFrontPanel(player, frontPanel.group(1), dir, irTime);

        } else if (isKnob) {
            IrState.Knob k = ir.getKnob();
            double velocity = 0;
            double acceleration = 0;
            if (codeBytes.equals(ir.getLastCodeBytes()) && timeDiff < 0.5) {
                // the knob is spinning: we can make useful calculations of speed and acceleration
                velocity = code.contains("knob_left") ? -1 / timeDiff : 1 / timeDiff;
                acceleration = (velocity - k.velocity()) / timeDiff;
                code += ".repeat";
            } else {
                ir.setLastCodeBytes(codeBytes);
                ir.setRepeatTime(0);
            }
            ir.setKnob(new IrState.Knob(true, velocity, acceleration, irTime, ir.getLastTime(), timeDiff));
            // the scrolling of the screens rate limits unless this is reset for every update
            ir.setStartHold(irTime);
            ir.setLastButton(code);
            processCode(player, lookupFunction(player, code, null), irTime);

        } else if (codeBytes.equals(ir.getLastCodeBytes())   // same button press as last one
                && (ir.getTimeDiff() < IR_MINTIME   // within the minimum time to be considered a repeat
                    // or within 2% of twice the repeat time, indicating that a repeat code was missed
                    || ir.getTimeDiff() < ir.getRepeatTime() * 2.02 && ir.getTimeDiff() > ir.getRepeatTime() * 1.98)) {
            holdCode(player, codeBytes);
            repeatCode(player, codeBytes);
            if (ir.getRepeatTime() == 0 || ir.getTimeDiff() > 0 && ir.getTimeDiff() < ir.getRepeatTime()) {
                // repeat time not yet set, or the last time diff is less than the estimate (excluding time diffs
                // less than 0, from out of order packets)
                ir.setRepeatTime(ir.getTimeDiff());
            }

        } else {
            ir.setStartHold(irTime);
            ir.setLastCodeBytes(codeBytes);
            ir.setRepeatTime(0);
            boolean pending = firePendingRelease(ir);
            if (!pending) {
                String mode = ScreenStack.of(player).mode();
                scheduleRelease(player, IR_SINGLETIME,
                        () -> checkRelease(player, "single", irTime, codeBytes, irTime + IR_SINGLETIME, mode));
            }
            String function = lookup(player, codeBytes, null);
            if (function != null) processCode(player, function, irTime);
        }
    }

    /** Perl: checkRelease — whether the button was released (single, double, hold_release) or is held further */
    boolean checkRelease(Player player, String releaseType, double startIrTime, String startCodeBytes,
                         double estIrTime, String origMode) {
        IrState ir = IrState.of(player);
        if (!Objects.equals(ScreenStack.of(player).mode(), origMode)) {
            LOGGER.debug("{}: ignoring checkRelease, the mode has changed", player.id());
            return false;
        }
        if (!startCodeBytes.equals(ir.getLastCodeBytes())) {
            // a different button was pressed, so the original must have been released
            if (!"hold_check".equals(releaseType)) releaseCode(player, startCodeBytes, releaseType, estIrTime);
            return false;
        }
        if (startIrTime != ir.getStartHold()) {
            // a double press possibly occurred
            if ("hold_check".equals(releaseType)) return false;
            if ("hold_release".equals(releaseType)) {
                releaseCode(player, startCodeBytes, releaseType, estIrTime);
                return false;
            }
            releaseCode(player, startCodeBytes, "double", estIrTime);
            double startHold = ir.getStartHold();
            scheduleRelease(player, IR_HOLDTIME, () -> checkRelease(player, "hold_check", startHold, startCodeBytes,
                    startHold + IR_HOLDTIME, origMode));
            // don't check for single press release
            return true;
        }
        if (estIrTime - ir.getLastTime() < IR_MINTIME) {
            // still holding the button down, so reschedule
            String type = releaseType;
            double next;
            if (estIrTime >= startIrTime + IR_HOLDTIME) {
                type = "hold_release";
                next = IR_HOLDTIME / 2;   // check for the hold release every half hold time
            } else if (estIrTime + IR_SINGLETIME > startIrTime + IR_HOLDTIME) {
                next = startIrTime + IR_HOLDTIME - estIrTime;
            } else {
                next = IR_SINGLETIME;
            }
            String nextType = type;
            scheduleRelease(player, next, () -> checkRelease(player, nextType, startIrTime, startCodeBytes,
                    estIrTime + next, origMode));
            return true;
        }
        // button released
        if (!"hold_check".equals(releaseType)) releaseCode(player, startCodeBytes, releaseType, estIrTime);
        return false;
    }

    private void releaseCode(Player player, String codeBytes, String releaseType, double irTime) {
        String function = lookup(player, codeBytes, releaseType);
        if (function != null) processCode(player, function, irTime);
    }

    /** Perl: holdCode — some buttons are handled once when held for a period of time */
    private void holdCode(Player player, String codeBytes) {
        IrState ir = IrState.of(player);
        double held = ir.holdTime();
        // the time for the hold firing took place within the last ir interval
        if (held >= IR_HOLDTIME && held - IR_HOLDTIME < ir.getTimeDiff()) {
            String function = lookup(player, codeBytes, "hold");
            if (function != null) processCode(player, function, ir.getLastTime());
        }
    }

    /** Perl: repeatCode — some buttons are handled repeatedly while held down */
    private void repeatCode(Player player, String codeBytes) {
        String function = lookup(player, codeBytes, "repeat");
        if (function != null) processCode(player, function, IrState.of(player).getLastTime());
    }

    /** Perl: processFrontPanel — the front panel sends down and up, the hold is timed here */
    private void processFrontPanel(Player player, String code, String dir, double irTime) {
        IrState ir = IrState.of(player);
        switch (dir) {
            case "repeat" -> {
                // we don't restart the hold timers as we also want to generate .hold events
                String button = code + ".repeat";
                ir.setLastButton(button);
                processCode(player, lookupFunction(player, button, null), irTime);
            }
            case "down" -> {
                ir.cancelHold();
                ir.setLastButton(code);
                ir.setStartHold(irTime);
                processCode(player, lookupFunction(player, code, null), irTime);
                // start timing for the hold time, preparing the .hold event for later
                double lastTime = ir.getLastTime();
                String codeBytes = ir.getLastCodeBytes();
                ir.hold(mailboxes.of(player.id()).schedule(() -> fireHold(player, code + ".hold", lastTime, codeBytes),
                        seconds(IR_HOLDTIME)));
            }
            default -> {   // up
                double held = irTime - ir.getStartHold();
                ir.cancelHold();
                // held longer than the time for a .hold event: a .hold_release follows; before it: .single
                if (held > IR_HOLDTIME) {
                    ir.setLastButton(code + ".hold_release");
                    processCode(player, lookupFunction(player, code + ".hold_release", null), ir.getLastTime());
                } else {
                    ir.setLastButton(code + ".single");
                    processCode(player, lookupFunction(player, code + ".single", null), irTime);
                }
            }
        }
    }

    /** Perl: fireHold — the .hold of a front panel button, unless another button came in between */
    private void fireHold(Player player, String button, double irTime, String startCodeBytes) {
        IrState ir = IrState.of(player);
        if (!startCodeBytes.equals(ir.getLastCodeBytes())) return;
        LOGGER.debug("{}: hold time expired - {}", player.id(), button);
        // must set lastButton so that button functions like 'passback' work
        ir.setLastButton(button);
        processCode(player, lookupFunction(player, button, null), irTime);
    }

    /** Perl: processCode — the function goes to the screens like the LMS command button with orFunction */
    private void processCode(Player player, String function, double irTime) {
        if (function == null) return;
        IrState.of(player).setLastFunction(function);
        press(player, function, irTime, null, true);
    }

    // =================================================================================================================
    // Perl: lookup, lookupFunction
    // =================================================================================================================

    /** Perl: lookup — the function of the code bytes with the press style; also sets the last button */
    private String lookup(Player player, String codeBytes, String modifier) {
        IrState ir = IrState.of(player);
        String button = ir.getRemote().button(codeBytes).orElse(codeBytes);
        if (modifier != null) button = button + "." + modifier;
        ir.setLastButton(button);
        return lookupFunction(player, button, null);
    }

    /**
     * Perl: lookupFunction — the function of the button in the mode (default: the screen shown), then in the class of
     * the mode (for an INPUT.* widget the screen that opened it), then in common
     */
    private String lookupFunction(Player player, String button, String mode) {
        ScreenHost screens = ScreenStack.of(player);
        String searched = mode != null ? mode : screens.mode();
        List<String> order = new ArrayList<>();
        order.add(searched);
        Matcher modeClass = searched != null ? MODE_CLASS.matcher(searched) : null;
        if (modeClass != null && modeClass.matches()) {
            if ("INPUT".equals(modeClass.group(1))) screens.callerMode().ifPresent(order::add);
            else order.add(modeClass.group(1).toLowerCase());
        }
        order.add("common");
        for (String each : order) {
            if (each == null) continue;
            String function = IrState.of(player).getRemote().function(each, button).orElse(null);
            if (function != null) {
                LOGGER.debug("{}: function {} for button {} in mode {} (current mode {})", player.id(), function,
                        button, each, searched);
                return function;
            }
        }
        return null;
    }

    // =================================================================================================================
    // Perl: executeButton and the helpers the screens use
    // =================================================================================================================

    /**
     * Perl: executeButton — runs the function of the button in the mode (default: the screen shown); with
     * orFunction the button may be a function name itself. Also the LMS command button.
     *
     * @param time the device time of the press; null for a button without one (the hold time starts anew)
     */
    public void press(Player player, String button, Double time, String mode, boolean orFunction) {
        IrState ir = IrState.of(player);
        ScreenHost screens = ScreenStack.of(player);
        String function = lookupFunction(player, button, mode);
        if (orFunction && function == null) function = button;
        if (function != null && !function.contains("brightness") && !function.equals("dead")
                && (!function.equals("0") || time == null)) {
            ScreenWakeup wakeup = directWakeup != null ? directWakeup
                    : wakeupProvider != null ? wakeupProvider.getIfAvailable() : null;
            if (wakeup != null) wakeup.wakeup(player, function);
        }
        if (time == null) ir.setLastTime(0);
        if (function == null) {
            LOGGER.debug("{}: no function for button {}", player.id(), button);
            return;
        }
        String in = mode != null ? mode : screens.mode();
        FallbackButtons fallback = directFallback != null ? directFallback
                : fallbackProvider != null ? fallbackProvider.getIfAvailable() : null;
        if (!screens.execute(in, function) && (fallback == null || !fallback.run(player, function)))
            LOGGER.warn("{}: button {} with function {} not handled in mode {}", player.id(), button, function, in);
    }

    /** Perl: passback of the widgets — the last button again, in the screen below them (executeButton with its mode) */
    public void passback(Player player, String mode) {
        if (mode == null) return;
        press(player, IrState.of(player).getLastButton(), IrState.of(player).getLastTime(), mode, false);
    }

    /** Perl: resendButton — the last button again, in the screen shown now (passback) */
    public void resendButton(Player player) {
        IrState ir = IrState.of(player);
        String button = ir.getLastButton();
        if (button == null) return;
        LOGGER.debug("{}: resending {}", player.id(), button);
        // strip off the down and up of front panel buttons
        processCode(player, lookupFunction(player, button.replaceFirst("\\.down|\\.up", ""), null), ir.getLastTime());
    }

    /** Perl: resetHoldStart */
    public void resetHoldStart(Player player) {
        IrState.of(player).setStartHold(IrState.of(player).getLastTime());
    }

    /**
     * Perl: repeatCount — how many steps a held button makes in the last interval: up to maxRate per second,
     * reached after the acceleration
     */
    public int repeatCount(Player player, int maxRate, double accel) {
        IrState ir = IrState.of(player);
        double held = ir.holdTime();
        // nothing on the initial time through
        if (held == 0) return 0;
        double timeDiff = ir.getTimeDiff();
        if (accel != 0) {
            if (maxRate != 0 && maxRate < held * accel) {
                // done accelerating: the repeats of the acceleration plus the max rate since then
                double flat = held - maxRate / accel;
                return (int) (maxRate * flat) - (int) (maxRate * (flat - timeDiff));
            }
            // the expected integer repeats now minus those at the last code (each term cast on its own, like Perl)
            return (int) accelCount(held, accel) - (int) accelCount(held - timeDiff, accel);
        }
        return (int) (maxRate * held) - (int) (maxRate * (held - timeDiff));
    }

    private static double accelCount(double time, double accel) {
        return 0.5 * accel * time * time;
    }

    // =================================================================================================================
    // The release timer, in the player's mailbox
    // =================================================================================================================

    private void scheduleRelease(Player player, double delaySeconds, BooleanSupplier check) {
        IrState ir = IrState.of(player);
        ir.release(mailboxes.of(player.id()).schedule(() -> {
            if (ir.releaseFired(check)) check.getAsBoolean();
        }, seconds(delaySeconds)), check);
    }

    /** Perl: firePendingTimer($client, \&checkRelease) — runs a pending check now; whether one was pending */
    private static boolean firePendingRelease(IrState ir) {
        BooleanSupplier check = ir.takeRelease();
        if (check == null) return false;
        check.getAsBoolean();
        return true;
    }

    private static Duration seconds(double seconds) {
        return Duration.ofNanos((long) (seconds * 1_000_000_000L));
    }

    private static double now() {
        return System.currentTimeMillis() / 1000.0;
    }
}
