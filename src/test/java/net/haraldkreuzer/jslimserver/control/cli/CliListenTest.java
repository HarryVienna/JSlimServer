package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandDropped;
import net.haraldkreuzer.jslimserver.control.dispatch.CommandStarted;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.PlayerLookup;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestEvent;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Perl: Slim::Plugin::CLI::Plugin listenCommand, listenQuery, subscribeCommand, cli_subscribe_notification */
class CliListenTest {

    private final Map<String, Consumer<Request>> dispatch = new HashMap<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void register() {
        RequestManager manager = mock(RequestManager.class);
        new CliRequests(manager, mock(PlayerLookup.class), mock(Players.class), null, null).register();
        ArgumentCaptor<List<String>> names = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Consumer<Request>> functions = ArgumentCaptor.forClass(Consumer.class);
        verify(manager, atLeastOnce())
                .addDispatch(names.capture(), anyInt(), anyInt(), anyInt(), functions.capture());
        for (int i = 0; i < names.getAllValues().size(); i++) {
            dispatch.put(String.join(" ", names.getAllValues().get(i)), functions.getAllValues().get(i));
        }
    }

    /** A connection whose listen state is real */
    private static CliConnection connection() {
        CliConnection connection = mock(CliConnection.class);
        Listen[] state = new Listen[1];
        doAnswer(inv -> state[0]).when(connection).listen();
        doAnswer(inv -> state[0] = inv.getArgument(0)).when(connection).listen(any());
        return connection;
    }

    private Request run(String name, CliConnection connection, String key, String value) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (key != null) params.put(key, value);
        Request request = new Request(null, Operation.of(name.split(" ")[0], false), params);
        request.setConnection(connection);
        dispatch.get(name).accept(request);
        return request;
    }

    @Test
    void listenSwitchesOnOffAndToggles() {
        CliConnection c = connection();
        run("listen _newvalue", c, "_newvalue", "1");
        assertThat(c.listen()).isInstanceOf(Listen.All.class);
        assertThat(run("listen ?", c, null, null).getResult("_listen")).isEqualTo(1);
        run("listen _newvalue", c, "_newvalue", "0");
        assertThat(c.listen()).isNull();
        run("listen _newvalue", c, null, null);
        assertThat(c.listen()).isInstanceOf(Listen.All.class);
        run("listen _newvalue", c, null, null);
        assertThat(c.listen()).isNull();
        assertThat(run("listen ?", c, null, null).getResult("_listen")).isEqualTo(0);
    }

    @Test
    void subscribeListsCommands_withoutAConnectionBadParams() {
        CliConnection c = connection();
        run("subscribe _functions", c, "_functions", "mixer,playlist");
        assertThat(c.listen()).isEqualTo(new Listen.Commands(List.of("mixer", "playlist")));
        run("subscribe _functions", c, null, null);
        assertThat(c.listen()).isNull();

        assertThat(run("listen _newvalue", null, "_newvalue", "1").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }

    @Test
    void notificationsGoToListenersButNotBackToTheSender() {
        CliConnection all = connection(), mixerOnly = connection(), playlistOnly = connection(), deaf = connection(),
                sender = connection();
        all.listen(new Listen.All());
        mixerOnly.listen(new Listen.Commands(List.of("mixer")));
        playlistOnly.listen(new Listen.Commands(List.of("playlist")));
        sender.listen(new Listen.All());

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_newvalue", "+5");
        Request request = new Request(null, Operation.of("mixer", "volume", false), params);
        request.setConnection(sender);
        request.setStatus(RequestStatus.DONE);

        CliNotifications.notify(request, List.of(all, mixerOnly, playlistOnly, deaf, sender));

        verify(all).send("mixer volume %2B5");
        verify(mixerOnly).send("mixer volume %2B5");
        verify(playlistOnly, never()).send(anyString());
        verify(deaf, never()).send(anyString());
        verify(sender, never()).send(anyString());
    }

    /** The notifications of a CLI server with these connections */
    private static CliNotifications notificationsTo(CliConnection... connections) {
        CliServer server = mock(CliServer.class);
        when(server.connections()).thenReturn(List.of(connections));
        return new CliNotifications(server);
    }

    /** Perl: @notificationQueue — the command first, then what it caused while it ran (on the player's thread) */
    @Test
    void whatACommandCausesComesAfterTheCommand() {
        CliConnection all = connection();
        all.listen(new Listen.All());
        CliNotifications notifications = notificationsTo(all);

        Request pause = new Request(null, Operation.of("pause", false), new LinkedHashMap<>(Map.of("_newvalue", "1")));
        Request caused = new Request(null, Operation.of("playlist", "pause", false),
                new LinkedHashMap<>(Map.of("_newvalue", 1)));
        notifications.on(new CommandStarted(pause));
        notifications.on(new RequestEvent(this, caused));
        verify(all, never()).send(anyString());
        pause.setStatus(RequestStatus.DONE);
        notifications.on(new RequestEvent(this, pause));

        var order = inOrder(all);
        order.verify(all).send("pause 1");
        order.verify(all).send("playlist pause 1");
    }

    /** Perl: executeDone takes the notification of a command back that did nothing — the others do not wait for it */
    @Test
    void aCommandThatDidNothingGivesUpItsPlace() {
        CliConnection all = connection();
        all.listen(new Listen.All());
        CliNotifications notifications = notificationsTo(all);

        Request power = new Request(null, Operation.of("power", false), new LinkedHashMap<>(Map.of("_newvalue", "1")));
        Request other = new Request(null, Operation.of("playlist", "stop", false), new LinkedHashMap<>());
        notifications.on(new CommandStarted(power));
        notifications.on(new RequestEvent(this, other));
        verify(all, never()).send(anyString());
        notifications.on(new CommandDropped(power));

        verify(all).send("playlist stop");
        verify(all, never()).send("power 1");
    }

    @Test
    void aFailedCommandIsNotNotified() {
        CliConnection all = connection();
        all.listen(new Listen.All());
        Request request = new Request(null, Operation.of("mixer", "volume", false), new LinkedHashMap<>());
        request.setStatus(RequestStatus.BAD_PARAMS);

        CliNotifications.notify(request, List.of(all));

        verify(all, never()).send(anyString());
    }
}
