package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.player.CommandListener;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every command a player executed is announced once, as the LMS command it is (Perl: a button, a timer or the alarm
 * runs $client->execute([...]), whose notification the subscribers get — 'sleep 900' from the sleep button,
 * 'mixer volume +1' from volume up, 'stop' and 'power 0' when the sleep time is over). A command translated from an
 * incoming non-query request arrives with {@code announcedExternally = true} and is already announced by that request;
 * all others are announced here.
 * <p>
 * Like the notification of a request, each announcement reserves its place at the start of the command (before the
 * notifications of what the command causes, e.g. 'power 0' before 'prefset server power 0'), and a command that did
 * nothing is dropped. Menu-triggered queue changes on display players are observed via {@link LibraryPlays.Observer}.
 */
@Component
public class CommandNotifications implements CommandListener, LibraryPlays.Observer {

    private final RequestNotifier notifier;

    /** Per-player stack of reserved notifications for in-flight PlayerControl commands (LIFO for nested calls like zap -> delete) */
    private final Map<PlayerId, Deque<Optional<Request>>> running = new ConcurrentHashMap<>();
    /** Per-player stack of reserved notifications for in-flight menu-triggered queue changes */
    private final Map<PlayerId, Deque<Request>> menuRunning = new ConcurrentHashMap<>();

    public CommandNotifications(RequestNotifier notifier) {
        this.notifier = notifier;
    }

    /** The command has its place among the notifications from now on, before what it causes */
    @Override
    public void starting(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source,
                         boolean announcedExternally) {
        Request reserved = null;
        if (!announcedExternally) {
            Notification n = notification(command);
            if (n != null) reserved = notifier.reserve(player, n.operation(), n.params());
        }
        running.computeIfAbsent(player.id(), _ -> new ArrayDeque<>()).push(Optional.ofNullable(reserved));
    }

    @Override
    public void executed(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source) {
        Request notification = popRunning(player.id());
        if (notification == null) return;
        // Perl: Jive.pm endOfTrackSleepCommand — $client->execute(['sleep', $remaining]), the time the command set
        if (command instanceof PlayerCommand.SleepEndOfTrack) {
            notification.getParams().put("_newvalue", number(player.sleepMinutes() * 60));
        }
        notifier.send(notification);
    }

    @Override
    public void skipped(Player player, PlayerCommand command, Optional<PlayerCommand.Source> source) {
        Request notification = popRunning(player.id());
        if (notification != null) notifier.drop(notification);
    }

    private Request popRunning(PlayerId playerId) {
        Deque<Optional<Request>> stack = running.get(playerId);
        if (stack == null || stack.isEmpty()) return null;
        Request reserved = stack.pop().orElse(null);
        if (stack.isEmpty()) running.remove(playerId, stack);
        return reserved;
    }

    // -------------------------------------------------------------------------
    // Menu-triggered queue changes (LibraryPlays.Observer)
    // -------------------------------------------------------------------------

    @Override
    public void starting(Player player, Placement placement, LibraryPlays.ChoiceOrigin origin) {
        Notification n = chosen(verb(placement), origin);
        Request reserved = notifier.reserve(player, n.operation(), n.params());
        menuRunning.computeIfAbsent(player.id(), _ -> new ArrayDeque<>()).push(reserved);
    }

    @Override
    public void executed(Player player, Placement placement, LibraryPlays.ChoiceOrigin origin, int itemCount) {
        Request notification = popMenu(player.id());
        if (notification == null) return;
        if (origin instanceof LibraryPlays.ChoiceOrigin.Library) {
            notification.addResult("count", itemCount);
        }
        notifier.send(notification);
        afterQueueChange(player, verb(placement), origin);
    }

    @Override
    public void skipped(Player player, Placement placement, LibraryPlays.ChoiceOrigin origin) {
        Request notification = popMenu(player.id());
        if (notification != null) notifier.drop(notification);
    }

    private Request popMenu(PlayerId playerId) {
        Deque<Request> stack = menuRunning.get(playerId);
        if (stack == null || stack.isEmpty()) return null;
        Request reserved = stack.pop();
        if (stack.isEmpty()) menuRunning.remove(playerId, stack);
        return reserved;
    }

    /**
     * What the LMS command of a change chosen on a player's menu notifies after it, as the request of the same command
     * does (PlaylistRequests): playlistcontrol a jump after a load and load_done after an insert; playlist
     * play|add|insert of a URL a jump after a load, then load_done.
     */
    private void afterQueueChange(Player player, QueueVerb verb, LibraryPlays.ChoiceOrigin origin) {
        boolean url = origin instanceof LibraryPlays.ChoiceOrigin.Url;
        if (verb == QueueVerb.LOAD) notifier.notify(player, Operation.of("playlist", "jump", false), null);
        if (url || verb == QueueVerb.INSERT) {
            notifier.notify(player, Operation.of("playlist", "load_done", false), null);
        }
    }

    /** How a change of the queue places its entries */
    enum QueueVerb { LOAD, ADD, INSERT }

    private static QueueVerb verb(Placement placement) {
        return switch (placement) {
            case PLAY -> QueueVerb.LOAD;
            case END -> QueueVerb.ADD;
            case NEXT -> QueueVerb.INSERT;
        };
    }

    /** The LMS command: its verbs and its parameters */
    record Notification(Operation operation, Map<String, Object> params) {
    }

    /** The LMS form of the command; null for none */
    static Notification notification(PlayerCommand command) {
        return switch (command) {
            case PlayerCommand.Play p -> of(Operation.of("play", false), "_fadein", number(p.fadeIn()));
            case PlayerCommand.Pause p -> of(Operation.of("pause", false), "_newvalue", flag(p.pause()),
                    "_fadein", number(p.fadeIn()), "_suppressShowBriefly", null);
            case PlayerCommand.Stop s -> of(Operation.of("stop", false));
            case PlayerCommand.Seek s -> of(Operation.of("time", false), "_newvalue", value(s.seconds(), s.relative()));
            case PlayerCommand.SetVolume v -> of(Operation.of("mixer", "volume", false),
                    "_newvalue", value(v.value(), v.relative()));
            case PlayerCommand.SetMixer m -> of(Operation.of("mixer", mixer(m), false),
                    "_newvalue", value(m.value(), m.relative()));
            case PlayerCommand.SetMuting m -> of(Operation.of("mixer", "muting", false), "_newvalue", flag(m.mute()));
            case PlayerCommand.SetPower p -> of(Operation.of("power", false), "_newvalue", flag(p.on()),
                    "_noplay", p.noPlay() ? "1" : null);
            case PlayerCommand.Sleep s -> of(Operation.of("sleep", false),
                    "_newvalue", number(s.after().toMillis() / 1000.0));
            // the time is the one the command sets (executed)
            case PlayerCommand.SleepEndOfTrack s -> of(Operation.of("sleep", false), "_newvalue", null);
            case PlayerCommand.SetName n -> of(Operation.of("name", false), "_newvalue", n.name());
            case PlayerCommand.Jump j -> of(Operation.of("playlist", "jump", false),
                    "_index", value(j.index(), j.relative()), "_fadein", number(j.fadeIn()),
                    "_noplay", j.noPlay() ? "1" : null, "_seekdata", null);
            case PlayerCommand.Delete d -> of(Operation.of("playlist", "delete", false), "_index", String.valueOf(d.index()));
            case PlayerCommand.Zap z -> of(Operation.of("playlist", "zap", false),
                    "_index", z.index() != null ? String.valueOf(z.index()) : null);
            case PlayerCommand.Move m -> of(Operation.of("playlist", "move", false),
                    "_fromindex", String.valueOf(m.from()), "_toindex", String.valueOf(m.to()));
            case PlayerCommand.Clear c -> of(Operation.of("playlist", "clear", false));
            case PlayerCommand.SetShuffle s -> of(Operation.of("playlist", "shuffle", false),
                    "_newvalue", s.mode() != null ? String.valueOf(s.mode()) : null);
            case PlayerCommand.SetRepeat r -> of(Operation.of("playlist", "repeat", false),
                    "_newvalue", r.mode() != null ? String.valueOf(r.mode()) : null);
            default -> null;
        };
    }

    /**
     * Perl: the command of the action of an entry chosen on a player's menu (Buttons::XMLBrowser playItem) —
     * playlistcontrol cmd:load|add|insert with the sort, the terms of the entry and play_index (the order the LMS
     * shows), or playlist play|add|insert $url $title.
     */
    private static Notification chosen(QueueVerb verb, LibraryPlays.ChoiceOrigin chosen) {
        String cmd = verb.name().toLowerCase(Locale.ROOT);
        return switch (chosen) {
            case LibraryPlays.ChoiceOrigin.Library l -> {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("cmd", cmd);
                if (l.sort() != null) params.put("sort", l.sort().name().toLowerCase(Locale.ROOT));
                params.putAll(BrowseFilterCodec.params(l.filter()));
                if (l.playIndex() != null) params.put("play_index", String.valueOf(l.playIndex()));
                yield new Notification(Operation.of("playlistcontrol", false), params);
            }
            case LibraryPlays.ChoiceOrigin.Url u -> of(Operation.of("playlist", verb == QueueVerb.LOAD ? "play" : cmd,
                    false), "_item", u.url(), "_title", u.title());
        };
    }

    private static Notification of(Operation operation, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Notification(operation, map);
    }

    private static String mixer(PlayerCommand.SetMixer m) {
        return m.control().name().replace("_", "").toLowerCase(Locale.ROOT);
    }

    private static String flag(Boolean value) {
        return value == null ? null : value ? "1" : "0";
    }

    /** A value, with its sign if it is relative (Perl: '+1', '-5') */
    private static String value(double value, boolean relative) {
        String text = number(value);
        return relative && value >= 0 ? "+" + text : text;
    }

    /** A number as Perl writes it: a whole one without a fraction; null for none */
    private static String number(Double value) {
        return value == null ? null : String.valueOf(PerlUtils.stringify(value));
    }
}
