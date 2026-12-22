package net.haraldkreuzer.jslimserver.core.device;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.*;

/**
 * The mailbox of one player: everything that changes the player's state runs as a
 * task here, one after the other, on one virtual thread. No locks in the domain code.
 * <ul>
 *   <li>{@link #post} — fire-and-forget (frames, buttons, timers); always queued, also from inside the mailbox;</li>
 *   <li>{@link #call}/{@link #run} — for callers that wait for the result (JSON-RPC, Cometd). Reentrant: a task of
 *       this mailbox that calls it again runs directly (otherwise it would wait for itself);</li>
 *   <li>{@link #schedule} — a timer that fires into the mailbox; cancelling it also stops a task that has already
 *       fired but not yet run (like Perl's killTimers in the single-threaded main loop).</li>
 * </ul>
 * An exception in a task is logged (post) or passed to the caller (call); the mailbox keeps working.
 */
public final class PlayerMailbox {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerMailbox.class);

    /** The mailbox whose task is running on the current thread. */
    private static final ScopedValue<PlayerMailbox> CURRENT = ScopedValue.newInstance();

    private final PlayerId playerId;
    private final ExecutorService executor;
    private final ScheduledExecutorService timers;
    private final Duration callTimeout;

    PlayerMailbox(PlayerId playerId, ScheduledExecutorService timers, Duration callTimeout) {
        this.playerId = playerId;
        this.timers = timers;
        this.callTimeout = callTimeout;
        this.executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("player-" + playerId).factory());
    }

    public PlayerId playerId() {
        return playerId;
    }

    /** True if the current thread runs a task of this mailbox. */
    public boolean isCurrent() {
        return CURRENT.isBound() && CURRENT.get() == this;
    }

    /** True if the current thread runs a task of the mailbox of the player (for a player that has no mailbox at hand) */
    public static boolean isCurrentFor(PlayerId player) {
        return CURRENT.isBound() && CURRENT.get().playerId.equals(player);
    }

    /** Queues the task; returns at once. */
    public void post(Runnable task) {
        try {
            executor.execute(() -> runLogged(task));
        } catch (RejectedExecutionException e) {
            LOGGER.debug("Mailbox of {} is closed, task dropped", playerId);
        }
    }

    /** Runs the task in the mailbox and waits for it; directly if already inside this mailbox. */
    public void run(Runnable task) {
        call(() -> {
            task.run();
            return null;
        });
    }

    /**
     * Runs the task in the mailbox and returns its result; directly if already inside this mailbox. Runtime
     * exceptions of the task reach the caller unchanged, checked ones wrapped in a {@link CompletionException}.
     *
     * @throws PlayerMailboxTimeoutException if the task has not finished within the call timeout
     */
    public <T> T call(Callable<T> task) {
        if (isCurrent()) return callDirect(task);
        if (CURRENT.isBound()) {
            // a player waiting for another player: candidate for a deadlock (without sync there should hardly be any)
            LOGGER.warn("Mailbox of {} waits for the mailbox of {}", CURRENT.get().playerId, playerId,
                    new Throwable("call stack"));
        }

        Future<T> future;
        try {
            future = executor.submit(() -> ScopedValue.where(CURRENT, this).call(task::call));
        } catch (RejectedExecutionException e) {
            throw new IllegalStateException("Mailbox of " + playerId + " is closed", e);
        }
        try {
            return future.get(callTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);   // not yet started: drop it; running: let it finish, never interrupt domain code
            throw new PlayerMailboxTimeoutException(playerId, callTimeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(false);
            throw new CompletionException(e);
        } catch (ExecutionException e) {
            throw rethrow(e.getCause());
        }
    }

    /**
     * Runs the task in the mailbox after the delay. Cancelling the returned future prevents the run, also when the
     * timer has already fired and the task is waiting in the mailbox.
     */
    public ScheduledFuture<?> schedule(Runnable task, Duration delay) {
        MailboxTimer timer = new MailboxTimer(task);
        timer.trigger = timers.schedule(() -> post(timer), Math.max(0, delay.toMillis()), TimeUnit.MILLISECONDS);
        return timer;
    }

    /** Stops the mailbox; queued tasks are dropped. */
    void close() {
        executor.shutdownNow();
    }

    private void runLogged(Runnable task) {
        try {
            ScopedValue.where(CURRENT, this).run(task);
        } catch (Throwable t) {
            LOGGER.error("Task in the mailbox of {} failed", playerId, t);
        }
    }

    private static <T> T callDirect(Callable<T> task) {
        try {
            return task.call();
        } catch (Exception e) {
            throw rethrow(e);
        }
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException r) return r;
        if (t instanceof Error e) throw e;
        return new CompletionException(t);
    }

    /** A task that a timer posts into the mailbox; {@link FutureTask#run} does nothing once it is cancelled. */
    private static final class MailboxTimer extends FutureTask<Void> implements ScheduledFuture<Void> {

        private volatile ScheduledFuture<?> trigger;

        MailboxTimer(Runnable task) {
            super(task, null);
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            trigger.cancel(false);
            return super.cancel(mayInterruptIfRunning);
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return trigger.getDelay(unit);
        }

        @Override
        public int compareTo(Delayed other) {
            return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
        }

        @Override
        protected void done() {
            // FutureTask keeps a failure for get(); timers have no caller, so log it like post does
            if (!isCancelled()) {
                try {
                    get();
                } catch (ExecutionException e) {
                    LOGGER.error("Timer task failed", e.getCause());
                } catch (InterruptedException | CancellationException ignored) {
                    // not possible after done
                }
            }
        }
    }
}
