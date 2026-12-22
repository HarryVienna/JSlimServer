package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * RequestManager.execute runs the requests of a player in its mailbox: many
 * concurrent commands, frames and button presses for one player leave a consistent state; queries that need no
 * player do not wait for it.
 */
class RequestMailboxTest {

    private static final String MAC = "00:04:20:2b:05:91";

    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private RequestManager manager;
    private Player client;

    /** Player state without any synchronisation — like the playlist of the port. */
    private final List<Integer> playlist = new ArrayList<>();
    private int playCount;
    private int buttonCount;
    private final List<String> threads = new CopyOnWriteArrayList<>();
    /** What the manager published */
    private final List<Object> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        client = mock(Player.class);
        when(client.id()).thenReturn(PlayerId.of(MAC));
        PlayerLookup lookup = mock(PlayerLookup.class);
        when(lookup.find(MAC)).thenReturn(client);
        @SuppressWarnings("unchecked")
        ObjectProvider<CommandRegistrar> registrars = mock(ObjectProvider.class);
        when(registrars.orderedStream()).thenAnswer(inv -> Stream.of((CommandRegistrar) r ->
                r.addDispatch(List.of("ping", "?"), 0, 1, 0, req -> req.addResult("pong", 1))));
        manager = new RequestManager(events::add, lookup, mailboxes, TestTexts.TRANSLATIONS, registrars);
        manager.afterSingletonsInstantiated();

        manager.addDispatch(List.of("playlist", "add", "_item"), 1, 0, 0, r -> {
            int size = playlist.size();
            Thread.yield();                                     // invite a race
            playlist.add(size, Integer.valueOf(r.getParam("_item")));
            threads.add(Thread.currentThread().getName());
        });
        manager.addDispatch(List.of("play"), 1, 0, 0, r -> {
            int count = playCount;
            Thread.yield();
            playCount = count + 1;
        });
        manager.addDispatch(List.of("albums"), 0, 1, 1, r -> r.addResult("thread", Thread.currentThread().getName()));
        manager.addDispatch(List.of("signalstrength", "?"), 1, 1, 0, r -> r.addResult("thread", Thread.currentThread().getName()));
    }

    @Test
    void initRegistersAllCommandRegistrars() {
        Request ping = manager.newRequest(null, List.of("ping", "?"));
        manager.execute(ping);
        assertThat(ping.getResult("pong")).isEqualTo(1);
    }

    @Test
    void aRequestRunsInTheLanguageTheClientAskedFor() {
        // Perl: languageOverride for the time of the request — in the player's mailbox and without a player
        manager.addDispatch(List.of("texts"), 1, 0, 0, r -> r.addResult("text", TestTexts.TRANSLATIONS.text("PLAYING")));
        manager.addDispatch(List.of("servertexts", "?"), 0, 1, 0,
                r -> r.addResult("text", TestTexts.TRANSLATIONS.text("PLAYING")));
        Request command = manager.newRequest(MAC, List.of("texts"));
        command.setLanguage(new Language("DE"));
        manager.execute(command);
        Request query = manager.newRequest(null, List.of("servertexts", "?"));
        query.setLanguage(new Language("DE"));
        manager.execute(query);
        Request plain = manager.newRequest(MAC, List.of("texts"));
        manager.execute(plain);

        assertThat(command.getResult("text")).isEqualTo("Aktueller Titel");
        assertThat(query.getResult("text")).isEqualTo("Aktueller Titel");
        assertThat(plain.getResult("text")).isEqualTo("Now Playing");
        // after the request the server's language again
        assertThat(TestTexts.TRANSLATIONS.text("PLAYING")).isEqualTo("Now Playing");
    }

    /**
     * Perl: execute queues the notification of a command, executeDone takes it back if the command did not end done —
     * a command that failed is not notified (a command still processing is)
     */
    @Test
    void aCommandThatFailedIsNotNotified() {
        manager.addDispatch(List.of("broken"), 1, 0, 0, r -> r.setStatus(RequestStatus.BAD_PARAMS));
        manager.addDispatch(List.of("later"), 1, 0, 0, r -> r.setStatus(RequestStatus.PROCESSING));
        Request broken = manager.newRequest(MAC, List.of("broken"));
        Request later = manager.newRequest(MAC, List.of("later"));

        manager.execute(broken);
        manager.execute(later);

        assertThat(events.stream().map(event -> switch (event) {
            case CommandStarted started -> "started " + started.request().getOperation().getCommand();
            case CommandDropped dropped -> "dropped " + dropped.request().getOperation().getCommand();
            case RequestEvent sent -> "sent " + sent.getRequest().getOperation().getCommand();
            default -> event.toString();
        })).containsExactly("started broken", "dropped broken", "started later", "sent later");
    }

    @AfterEach
    void tearDown() {
        mailboxes.shutdown();
    }

    @Test
    void concurrentCommandsFramesAndButtonsLeaveAConsistentState() throws Exception {
        int perCaller = 200;
        PlayerMailbox mailbox = mailboxes.of(PlayerId.of(MAC));
        try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int c = 0; c < 4; c++) {
                int base = c * perCaller;
                // JSON-RPC/Cometd: waits for the result
                callers.submit(() -> {
                    for (int i = 0; i < perCaller; i++) {
                        manager.execute(manager.newRequest(MAC, List.of("playlist", "add", base + i)));
                        manager.execute(manager.newRequest(MAC, List.of("play")));
                    }
                });
                // SlimProto frames and IR: fire-and-forget, a button press runs a command from inside the mailbox
                callers.submit(() -> {
                    for (int i = 0; i < perCaller; i++) {
                        mailbox.post(() -> {
                            int count = buttonCount;
                            Thread.yield();
                            buttonCount = count + 1;
                            manager.execute(manager.newRequest(MAC, List.of("play")));
                        });
                    }
                });
            }
        }
        mailbox.run(() -> { });   // everything posted is done

        assertThat(playlist).hasSize(4 * perCaller).doesNotHaveDuplicates();
        assertThat(playCount).isEqualTo(2 * 4 * perCaller);
        assertThat(buttonCount).isEqualTo(4 * perCaller);
        assertThat(threads).containsOnly("player-" + MAC);
    }

    @Test
    void queryForAPlayerRunsInItsMailbox() {
        Request request = manager.newRequest(MAC, List.of("signalstrength", "?"));
        manager.execute(request);
        assertThat(request.getResults().get("thread")).isEqualTo("player-" + MAC);
    }

    @Test
    void libraryQueryDoesNotWaitForTheBusyPlayer() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        mailboxes.of(PlayerId.of(MAC)).post(() -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        Request request = manager.newRequest(MAC, List.of("albums"));
        manager.execute(request);
        release.countDown();

        assertThat(request.getResults().get("thread")).isEqualTo(Thread.currentThread().getName());
    }
}
