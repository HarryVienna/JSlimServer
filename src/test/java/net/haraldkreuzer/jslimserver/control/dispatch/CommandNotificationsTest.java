package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.LibraryFilter;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackSort;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.menu.library.LibraryPlays;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Every executed command is announced once: a command of a button, a timer or a query as the LMS
 * command it is, measured against LMS 8.3.0 ('sleep 900', 'mixer volume +1', 'power 0 ', 'playlist jump +1   ',
 * 'playlist repeat '); a command of a request by that request only.
 */
class CommandNotificationsTest {

    private static final String MAC = "00:04:20:2b:05:91";

    private final Player player = mock(Player.class);
    private final PlayerControl control = mock(PlayerControl.class);
    /** The notifications sent, as the CLI writes them */
    private final List<String> announced = new ArrayList<>();
    /** Every event of the notifier: started, sent and dropped notifications */
    private final List<String> events = new ArrayList<>();
    private RequestCommands commands;
    private RequestNotifier notifier;
    private CommandNotifications notifications;
    /** What the command does while it runs (the notifications it causes); whether it has something to do */
    private Runnable whileRunning = () -> { };
    private boolean done = true;

    @BeforeEach
    void setUp() {
        when(player.id()).thenReturn(PlayerId.of(MAC));
        commands = new RequestCommands(control);
        notifier = new RequestNotifier(event -> {
            switch (event) {
                case CommandStarted s -> events.add("started " + text(s.request()));
                case CommandDropped d -> events.add("dropped " + text(d.request()));
                case RequestEvent r -> {
                    events.add("sent " + text(r.getRequest()));
                    announced.add(text(r.getRequest()));
                }
                default -> throw new AssertionError(event);
            }
        });
        notifications = new CommandNotifications(notifier);
        // PlayerControl tells its listeners that the command starts, then whether it was done, the command without the
        // wrapper of a controller
        when(control.execute(any(PlayerId.class), any())).thenAnswer(call -> runCommand(call.getArgument(1), false));
        when(control.executeAnnounced(any(PlayerId.class), any())).thenAnswer(call -> runCommand(call.getArgument(1), true));
    }

    private boolean runCommand(PlayerCommand command, boolean announcedExternally) {
        if (command instanceof PlayerCommand.FromController c) command = c.command();
        notifications.starting(player, command, Optional.empty(), announcedExternally);
        whileRunning.run();
        if (done) notifications.executed(player, command, Optional.empty());
        else notifications.skipped(player, command, Optional.empty());
        return done;
    }

    private void fromMenu(LibraryPlays.QueueChange change, Placement placement) {
        LibraryPlays.ChoiceOrigin origin = change.choiceOrigin();
        if (origin != null) notifications.starting(player, placement, origin);
        boolean ok = control.execute(PlayerId.of(MAC), change.command(placement));
        if (origin != null) {
            if (ok) notifications.executed(player, placement, origin, change.items().size());
            else notifications.skipped(player, placement, origin);
        }
    }

    private static String text(Request request) {
        return String.join(" ", request.renderAsArray());
    }

    /** What a button or a timer gives (CommonFunctions, PlayerControl sleepPowerOff) */
    private void fromTheCore(PlayerCommand command) {
        control.execute(PlayerId.of(MAC), command);
    }

    @Test
    void theCommandsOfButtonsAndTimersAreAnnouncedAsTheLmsCommands() {
        fromTheCore(new PlayerCommand.Sleep(Duration.ofSeconds(900)));
        fromTheCore(new PlayerCommand.SetVolume(1, true));
        fromTheCore(new PlayerCommand.SetVolume(-2, true));
        fromTheCore(new PlayerCommand.SetMuting(true));
        fromTheCore(new PlayerCommand.SetPower(false, false));
        fromTheCore(new PlayerCommand.Stop());
        fromTheCore(new PlayerCommand.Jump(1, true, false));
        fromTheCore(new PlayerCommand.SetRepeat(null));
        fromTheCore(new PlayerCommand.SetShuffle(null));
        fromTheCore(new PlayerCommand.Pause(true));
        fromTheCore(new PlayerCommand.Seek(-5, true));
        fromTheCore(new PlayerCommand.SetMixer(MixerControl.STEREO_XL, 2, false));
        fromTheCore(new PlayerCommand.Zap(2, "Zapped Songs"));

        assertThat(announced).containsExactly(
                "sleep 900",
                "mixer volume +1",
                "mixer volume -2",
                "mixer muting 1",
                "power 0 ",
                "stop",
                "playlist jump +1   ",
                "playlist repeat ",
                "playlist shuffle ",
                "pause 1  ",
                "time -5",
                "mixer stereoxl 2",
                "playlist zap 2");
    }

    /**
     * Perl: Buttons::XMLBrowser playItem runs the command of the chosen entry's action — measured on LMS 8.3.0:
     * 'playlistcontrol cmd:load sort:albumtrack album_id:339 play_index:5', 'playlistcontrol cmd:add track_id:5964',
     * 'playlistcontrol cmd:insert album_id:339' with load_done; a load jumps
     */
    @Test
    void aChangeChosenOnAPlayersMenuIsAnnouncedAsTheCommandOfItsEntry() {
        LibraryTrack track = new LibraryTrack(5964L, "file:///a.flac");
        fromMenu(new LibraryPlays.QueueChange(List.of(track), 5, null, PlayerCommand.Origin.LIBRARY,
                new LibraryPlays.ChoiceOrigin.Library(LibraryFilter.NONE.withAlbum(339L), TrackSort.ALBUMTRACK, 5)),
                Placement.PLAY);
        fromMenu(new LibraryPlays.QueueChange(List.of(track), null, null, PlayerCommand.Origin.LIBRARY,
                new LibraryPlays.ChoiceOrigin.Library(LibraryFilter.NONE.withTrack(5964L), null, null)),
                Placement.END);
        fromMenu(new LibraryPlays.QueueChange(List.of(track), null, null, PlayerCommand.Origin.LIBRARY,
                new LibraryPlays.ChoiceOrigin.Library(LibraryFilter.NONE.withAlbum(339L), null, null)),
                Placement.NEXT);

        assertThat(announced).containsExactly(
                "playlistcontrol cmd:load sort:albumtrack album_id:339 play_index:5 count:1",
                "playlist jump",
                "playlistcontrol cmd:add track_id:5964 count:1",
                "playlistcontrol cmd:insert album_id:339 count:1",
                "playlist load_done");
    }

    /** Perl: Buttons::XMLBrowser playItem of an audio entry — playlist play|add|insert $url $title */
    @Test
    void aUrlChosenOnAPlayersMenuIsAnnouncedAsPlaylistPlay() {
        RemoteEntry radio = new RemoteEntry("http://radio.example/stream", "Radio", null, 0);
        fromMenu(new LibraryPlays.QueueChange(List.of(radio), 0, null, PlayerCommand.Origin.ITEM,
                new LibraryPlays.ChoiceOrigin.Url(radio.url(), "Radio")), Placement.PLAY);
        fromTheCore(new PlayerCommand.Add(List.of(radio), PlayerCommand.Origin.ITEM));

        assertThat(announced).containsExactly(
                "playlist play http://radio.example/stream Radio",
                "playlist jump",
                "playlist load_done");
    }

    @Test
    void nestedCommandsUnwindOnPerPlayerStack() {
        whileRunning = () -> {
            whileRunning = () -> { };
            fromTheCore(new PlayerCommand.Delete(2));
        };

        fromTheCore(new PlayerCommand.Zap(2, "Zapped Songs"));

        assertThat(events).containsExactly(
                "started playlist zap 2",
                "started playlist delete 2",
                "sent playlist delete 2",
                "sent playlist zap 2");
    }

    @Test
    void theEndOfTrackSleepIsAnnouncedWithTheTimeItSet() {
        when(player.sleepMinutes()).thenReturn(3.5);
        Request query = new Request(player, Operation.of("jiveendoftracksleep", true), new HashMap<>());

        commands.execute(query, new PlayerCommand.SleepEndOfTrack());

        // Perl: $client->execute(['sleep', $remaining]) — a query has no notification of its own
        assertThat(announced).containsExactly("sleep 210");
    }

    @Test
    void aCommandOfARequestIsAnnouncedByTheRequestOnly() {
        Request sleep = new Request(player, Operation.of("sleep", false), new HashMap<>());
        Request power = new Request(player, Operation.of("power", false), new HashMap<>());

        commands.execute(sleep, new PlayerCommand.Sleep(Duration.ofSeconds(900)));
        commands.execute(power, new PlayerCommand.FromController(new PlayerCommand.SetPower(true, false), 3, null, null));
        commands.executeAnnounced(player, new PlayerCommand.Clear());

        assertThat(announced).isEmpty();
        // afterwards the same kind of command from a button is announced again
        fromTheCore(new PlayerCommand.Sleep(Duration.ofSeconds(900)));
        assertThat(announced).containsExactly("sleep 900");
    }

    /** Perl: execute queues the notification when the command starts — 'power 0 ' before 'prefset server power 0' */
    @Test
    void theCommandHasItsPlaceBeforeWhatItCauses() {
        whileRunning = () -> notifier.notify(player, Operation.of("prefset", false),
                new LinkedHashMap<>(Map.of("_newvalue", "0")));

        fromTheCore(new PlayerCommand.SetPower(false, false));

        assertThat(events).containsExactly("started power 0 ", "sent prefset 0", "sent power 0 ");
    }

    /** Perl: a command that returns before setStatusDone is not notified */
    @Test
    void aCommandThatHadNothingToDoIsNotAnnounced() {
        done = false;

        fromTheCore(new PlayerCommand.SetPower(true, false));

        assertThat(events).containsExactly("started power 1 ", "dropped power 1 ");
        assertThat(announced).isEmpty();
    }

    @Test
    void theCommandsOfTheQueueByListHaveNoLmsFormOfTheirOwn() {
        fromTheCore(new PlayerCommand.Add(List.of(), PlayerCommand.Origin.ITEM));
        fromTheCore(new PlayerCommand.Remove(List.of()));

        assertThat(announced).isEmpty();
    }
}
