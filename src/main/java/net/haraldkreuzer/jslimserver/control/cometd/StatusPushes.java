package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import jakarta.annotation.PreDestroy;
import net.haraldkreuzer.jslimserver.control.dispatch.PushTarget;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.control.settings.PlayerPrefs;
import net.haraldkreuzer.jslimserver.control.settings.ServerPrefs;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Playback;
import net.haraldkreuzer.jslimserver.core.event.ServerEvent;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The pushes of the subscribed {@code status} and {@code serverstatus} queries, over Cometd and the CLI. A change of a
 * player or the server (domain event) runs the stored subscription request again after a delay and sends its answer
 * to its target; changes that follow each other within the delay give one push (Perl: %subscribers,
 * registerAutoExecute, the %subscribers part of Request::notify with statusQuery_filter and serverstatusQuery_filter,
 * killOneTimer + setTimer, __autoexecute).
 * <p>
 * The delays are Perl's: the filter returns n, the answer comes n − 1 seconds later.
 */
@Component
public class StatusPushes {

    private static final Logger LOGGER = LoggerFactory.getLogger(StatusPushes.class);

    /** Perl: the default 1.3 of statusQuery_filter and serverstatusQuery_filter, for bursts of commands */
    private static final long DEFAULT_DELAY_MS = 300;

    /** Perl statusQuery_filter: the player prefs that pass the filter */
    private static final Set<String> STATUS_PLAYER_PREFS = Set.of("alarmSnoozeSeconds", "digitalVolumeControl", "libraryId");

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*([+-]?(\\d+\\.?\\d*|\\.\\d+))");

    /**
     * A subscribed query (Perl: $subscribers{$cnxid}{$name}{$clientid}): where its answers go, the query (status or
     * serverstatus), the player (null for none), the request run again, and the timer of subscribe:N.
     */
    public record Subscription(PushTarget target, String name, PlayerId playerId, Request request,
                               ScheduledFuture<?> periodic) {
        static String key(String owner, String name, PlayerId playerId) {
            return owner + "|" + name + "|" + (playerId != null ? playerId.value() : "global");
        }
    }

    private static final class Entry {
        final Subscription subscription;
        boolean cancelled;

        Entry(Subscription subscription) {
            this.subscription = subscription;
        }
    }

    private record PendingPush(Instant dueAt, ScheduledFuture<?> task) {
    }

    /** Key of subscriptions whose query executes identically and can share one snapshot result */
    private record SnapshotKey(String name, PlayerId playerId, Language language, Map<String, Object> queryParams) {
        static SnapshotKey of(Subscription sub) {
            Request req = sub.request();
            Map<String, Object> params = new HashMap<>(req.getParams());
            params.remove("subscribe");
            return new SnapshotKey(sub.name(), sub.playerId(), req.getLanguage(), params);
        }
    }

    private final RequestManager requestManager;
    private final ServerPrefs serverPrefs;
    private final PlayerPrefs playerPrefs;

    /** One pending push per player with earliest-deadline semantics */
    private final Map<PlayerId, PendingPush> pendingStatus = new ConcurrentHashMap<>();
    /**
     * One pending push per serverstatus subscription (Perl: one timer per subscription): each has its own filter,
     * a pref change reaches only those with a prefs: or playerprefs: list
     */
    private final Map<String, PendingPush> pendingServerStatus = new ConcurrentHashMap<>();

    /** Perl: %subscribers — by owner, query and player */
    private final Map<String, Entry> subscriptions = new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "status-push-timer");
        t.setDaemon(true);
        return t;
    });

    private final ExecutorService pushExecutor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("status-push-", 0).factory());

    public StatusPushes(RequestManager requestManager, ServerPrefs serverPrefs, PlayerPrefs playerPrefs) {
        this.requestManager = requestManager;
        this.serverPrefs = serverPrefs;
        this.playerPrefs = playerPrefs;
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
        pushExecutor.shutdownNow();
    }

    // =================================================================================================================
    // Subscriptions — Perl: registerAutoExecute
    // =================================================================================================================

    /**
     * Perl: registerAutoExecute($timeout) of statusQuery and serverstatusQuery — the executed request is stored for
     * its target, replacing the one of the same owner, query and player; a timeout "-" only cancels that one, a
     * timeout &gt; 0 also pushes every timeout seconds.
     *
     * @param timeout the value of subscribe: (null: none)
     */
    public void subscribe(PushTarget target, Request request, String timeout) {
        String name = subscriptionName(request);
        if (name == null) return;
        PlayerId playerId = request.getPlayerId();
        String key = Subscription.key(target.owner(), name, playerId);
        remove(subscriptions.remove(key));

        if (timeout == null || "-".equals(timeout)) return;
        double seconds = perlNumber(timeout);
        ScheduledFuture<?> periodic = null;
        if (seconds > 0) {
            long ms = Math.max(1, Math.round(seconds * 1000));
            periodic = scheduler.scheduleAtFixedRate(() -> {
                Entry entry = subscriptions.get(key);
                if (entry != null) dispatchPush(List.of(entry));
            }, ms, ms, TimeUnit.MILLISECONDS);
        }
        subscriptions.put(key, new Entry(new Subscription(target, name, playerId, request, periodic)));
    }

    private static String subscriptionName(Request request) {
        if (request.getOperation() == null || request.getOperation().getCommand() == null) return null;
        String cmd = request.getOperation().getCommand();
        String sub = request.getOperation().getSubCommand();
        return sub != null ? cmd + " " + sub : cmd;
    }

    /** The subscriptions of an owner that match (e.g. of an unsubscribed Cometd channel) end */
    public void unsubscribe(String owner, Predicate<Subscription> which) {
        subscriptions.values().removeIf(entry -> {
            Subscription sub = entry.subscription;
            if (!sub.target().owner().equals(owner) || !which.test(sub)) return false;
            remove(entry);
            return true;
        });
    }

    /** Perl: unregisterAutoExecute of a connection — every subscription of the owner ends (it is gone) */
    public void unsubscribeAll(String owner) {
        unsubscribe(owner, sub -> true);
    }

    /** The timers of a subscription that ended or was replaced: its subscribe:N and a pending serverstatus push */
    private void remove(Entry entry) {
        if (entry == null) return;
        Subscription sub = entry.subscription;
        if (sub.periodic() != null) sub.periodic().cancel(false);
        PendingPush pending = pendingServerStatus.remove(Subscription.key(sub.target().owner(), sub.name(),
                sub.playerId()));
        if (pending != null) pending.task().cancel(false);
        synchronized (entry) {
            entry.cancelled = true;
        }
    }

    /** Perl's number of a string: the leading number, 0 for none */
    private static double perlNumber(String text) {
        Matcher m = LEADING_NUMBER.matcher(text);
        return m.find() ? Double.parseDouble(m.group(1)) : 0;
    }

    // =================================================================================================================
    // Domain events
    // =================================================================================================================

    /**
     * A change of the player pushes its status. Unlike Perl: Perl's statusQuery_filter also
     * pushes after every notified command of the player that changes nothing (alarm update with the same values,
     * jivealarmvolume with the same volume …); the status of such a push is the one the client has, so Java pushes on
     * the domain events only.
     */
    @EventListener
    public void on(PlayerEvent event) {
        if (event instanceof PlayerEvent.Message) return;   // Perl: _playersMessage does not notify
        if (event instanceof PlayerEvent.IdleChanged) return;   // Perl: dimming the display notifies nothing
        if (event instanceof PlayerEvent.PlaylistRefresh) return;   // Perl: refreshPlaylist is the screen only
        if (event instanceof PlayerEvent.UnknownIr) return;   // Perl: unknownir is not a status change
        schedulePlayerStatus(event.playerId(), statusDelayMs(event));
        if (changesServerStatus(event)) scheduleServerStatus(DEFAULT_DELAY_MS);
    }

    @EventListener
    public void on(ServerEvent event) {
        switch (event) {
            // Perl serverstatusQuery_filter: rescan, wipecache (and rescan done) → 1.3
            case ServerEvent.ScanStarted _, ServerEvent.ScanFinished _ -> scheduleServerStatus(DEFAULT_DELAY_MS);
            // the change of the cliport pref is a SettingsChanged; the socket itself is in no status
            case ServerEvent.CliListening _ -> { }
        }
    }

    /**
     * Perl serverstatusQuery_filter: prefset of a pref with an LMS name, if a subscription has a prefs: list (Perl's
     * grep($reqpref, @list) is true for any pref as soon as the list is not empty)
     */
    @EventListener
    public void on(SettingsChanged.Global<?> change) {
        if (!serverPrefs.changed(change).isEmpty()) scheduleServerStatus(DEFAULT_DELAY_MS, has("prefs"));
    }

    /**
     * Perl: statusQuery_filter — a player pref of STATUS_PLAYER_PREFS; serverstatusQuery_filter — any player pref
     * with an LMS name, if a subscription has a playerprefs: list (Perl's grep is true for any pref then). What the
     * player remembers (volume, power …) has its own events.
     */
    @EventListener
    public void on(SettingsChanged.PerPlayer<?> change) {
        Set<String> changed = playerPrefs.changed(change);
        if (changed.isEmpty()) return;
        // The name is in the status and in players_loop of every serverstatus (Perl: the command name pushes to every
        // subscription). Unlike Perl: the same change as playerpref playername (the WebUI's
        // settings) reaches in Perl only the subscriptions with a playerprefs: list — the player lists of the other
        // clients kept the old name until a reload. Here any change of the name pushes to all.
        boolean renamed = changed.contains("playername");
        if (renamed || changed.stream().anyMatch(STATUS_PLAYER_PREFS::contains))
            schedulePlayerStatus(change.playerId(), DEFAULT_DELAY_MS);
        scheduleServerStatus(DEFAULT_DELAY_MS, renamed ? sub -> true : has("playerprefs"));
    }

    /** Perl: statusQuery_filter */
    static long statusDelayMs(PlayerEvent event) {
        return switch (event) {
            // suppress frequent updates during volume changes (3)
            case PlayerEvent.VolumeChanged v -> 2000;
            // a tad more time for muting to leave room for the fade to finish, bug 5255 (1.4)
            case PlayerEvent.MutingChanged m -> 400;
            // stop is often followed by a new play command, e.g. with track skip (2.0)
            case PlayerEvent.PlaybackStateChanged s when s.state() == Playback.STOPPED -> 1000;
            // comes with the stop
            case PlayerEvent.QueueFinished f -> 1000;
            // likely followed by a newsong; only needed if that is delayed, as with remote tracks (2.5)
            case PlayerEvent.StreamOpened o -> 1500;
            default -> DEFAULT_DELAY_MS;
        };
    }

    /** Perl serverstatusQuery_filter: client notifications, power (the name: {@link #onSettings}) */
    static boolean changesServerStatus(PlayerEvent event) {
        return switch (event) {
            case PlayerEvent.Connected c -> true;
            case PlayerEvent.Reconnected r -> true;
            case PlayerEvent.Disconnected d -> true;
            case PlayerEvent.Forgotten f -> true;
            case PlayerEvent.PowerChanged p -> true;
            default -> false;
        };
    }

    /** The subscriptions whose request has the parameter (Perl: the filter reads the params of its own request) */
    private static Predicate<Subscription> has(String param) {
        return sub -> sub.request().getParam(param) != null;
    }

    private List<Entry> serverStatusSubscriptions() {
        return subscriptions.values().stream().filter(e -> "serverstatus".equals(e.subscription.name())).toList();
    }

    /** The status subscriptions of a player; one without a player follows every player */
    private List<Entry> statusSubscriptions(PlayerId playerId) {
        return subscriptions.values().stream()
                .filter(e -> "status".equals(e.subscription.name()))
                .filter(e -> e.subscription.playerId() == null || e.subscription.playerId().equals(playerId))
                .toList();
    }

    // =================================================================================================================
    // Scheduling — Perl: killOneTimer + setTimer, __autoexecute
    // =================================================================================================================

    private void schedulePlayerStatus(PlayerId playerId, long delayMs) {
        if (statusSubscriptions(playerId).isEmpty()) return;
        Instant dueAt = Instant.now().plusMillis(delayMs);
        pendingStatus.compute(playerId, (id, existing) -> {
            if (existing != null && !existing.task().isDone() && !dueAt.isBefore(existing.dueAt())) {
                return existing;
            }
            if (existing != null) existing.task().cancel(false);
            PendingPush[] holder = new PendingPush[1];
            ScheduledFuture<?> task = scheduler.schedule(() -> {
                pendingStatus.remove(id, holder[0]);
                dispatchPush(statusSubscriptions(id));
            }, delayMs, TimeUnit.MILLISECONDS);
            holder[0] = new PendingPush(dueAt, task);
            return holder[0];
        });
    }

    private void scheduleServerStatus(long delayMs) {
        scheduleServerStatus(delayMs, sub -> true);
    }

    /** Perl: killOneTimer + setTimer of each serverstatus subscription whose filter lets the change through */
    private void scheduleServerStatus(long delayMs, Predicate<Subscription> which) {
        Instant dueAt = Instant.now().plusMillis(delayMs);
        for (Entry entry : serverStatusSubscriptions()) {
            Subscription sub = entry.subscription;
            if (!which.test(sub)) continue;
            String key = Subscription.key(sub.target().owner(), sub.name(), sub.playerId());
            pendingServerStatus.compute(key, (k, existing) -> {
                if (existing != null && !existing.task().isDone() && !dueAt.isBefore(existing.dueAt())) {
                    return existing;
                }
                if (existing != null) existing.task().cancel(false);
                PendingPush[] holder = new PendingPush[1];
                ScheduledFuture<?> task = scheduler.schedule(() -> {
                    pendingServerStatus.remove(k, holder[0]);
                    // the subscription as it is then (an ended one has its timer cancelled)
                    Entry now = subscriptions.get(k);
                    if (now != null) dispatchPush(List.of(now));
                }, delayMs, TimeUnit.MILLISECONDS);
                holder[0] = new PendingPush(dueAt, task);
                return holder[0];
            });
        }
    }

    private void dispatchPush(List<Entry> entries) {
        if (entries.isEmpty()) return;
        try {
            pushExecutor.execute(() -> push(entries));
        } catch (RuntimeException ignored) {
            // shutting down
        }
    }

    /**
     * Perl: __autoexecute — execute, the callback to its target. Subscriptions with identical query parameters and
     * language share one snapshot execution, while each target still gets its own fresh Request instance.
     */
    private void push(List<Entry> entries) {
        Map<SnapshotKey, List<Entry>> groups = new LinkedHashMap<>();
        for (Entry entry : entries) {
            synchronized (entry) {
                if (entry.cancelled) continue;
            }
            groups.computeIfAbsent(SnapshotKey.of(entry.subscription), _ -> new ArrayList<>()).add(entry);
        }
        for (List<Entry> group : groups.values()) {
            Entry first = group.getFirst();
            Request executed;
            try {
                executed = first.subscription.request().rerun();
                requestManager.execute(executed);
            } catch (Exception e) {
                LOGGER.error("{} push to {} failed: {}", first.subscription.name(),
                        first.subscription.target().owner(), e.getMessage(), e);
                continue;
            }
            deliver(first, executed);
            for (int i = 1; i < group.size(); i++) {
                Entry other = group.get(i);
                Request copy = other.subscription.request().rerun();
                executed.getResults().forEach(copy::addResult);
                deliver(other, copy);
            }
        }
    }

    private static void deliver(Entry entry, Request request) {
        synchronized (entry) {
            if (entry.cancelled) return;
            try {
                entry.subscription.target().push(request);
            } catch (Exception e) {
                LOGGER.error("{} push to {} failed: {}", entry.subscription.name(),
                        entry.subscription.target().owner(), e.getMessage(), e);
            }
        }
    }
}
