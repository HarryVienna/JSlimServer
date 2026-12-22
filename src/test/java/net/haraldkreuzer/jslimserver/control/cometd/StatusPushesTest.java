package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Playback;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.control.dispatch.PushTarget;
import net.haraldkreuzer.jslimserver.control.settings.PlayerPrefs;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The delays and the serverstatus events of Perl's statusQuery_filter and serverstatusQuery_filter. */
class StatusPushesTest {

    private static final PlayerId P = PlayerId.of("00:04:20:2b:05:91");
    private static final PlayerId TOUCH = PlayerId.of("00:04:20:23:1a:4b");

    @Test
    void delaysAreThoseOfPerlMinusOneSecond() {
        assertThat(StatusPushes.statusDelayMs(new PlayerEvent.VolumeChanged(P, 30))).isEqualTo(2000);
        assertThat(StatusPushes.statusDelayMs(new PlayerEvent.PlaybackStateChanged(P, Playback.STOPPED))).isEqualTo(1000);
        assertThat(StatusPushes.statusDelayMs(new PlayerEvent.StreamOpened(P, "http://x"))).isEqualTo(1500);
        assertThat(StatusPushes.statusDelayMs(new PlayerEvent.PlaybackStateChanged(P, Playback.PAUSED))).isEqualTo(300);
        assertThat(StatusPushes.statusDelayMs(new PlayerEvent.NewSong(P, 1))).isEqualTo(300);
        assertThat(StatusPushes.statusDelayMs(new PlayerEvent.SleepChanged(P, Duration.ZERO))).isEqualTo(300);
    }

    @Test
    void serverStatusFollowsConnectionsAndPower() {
        assertThat(StatusPushes.changesServerStatus(new PlayerEvent.Connected(P))).isTrue();
        assertThat(StatusPushes.changesServerStatus(new PlayerEvent.Reconnected(P))).isTrue();
        assertThat(StatusPushes.changesServerStatus(new PlayerEvent.Disconnected(P))).isTrue();
        assertThat(StatusPushes.changesServerStatus(new PlayerEvent.PowerChanged(P, false))).isTrue();
        assertThat(StatusPushes.changesServerStatus(new PlayerEvent.VolumeChanged(P, 30))).isFalse();
        assertThat(StatusPushes.changesServerStatus(new PlayerEvent.PlaylistChanged(P))).isFalse();
    }

    /** A target that records what it got */
    private record Target(String owner, String channel, List<Request> got) implements PushTarget {
        Target(String owner, String channel) {
            this(owner, channel, new CopyOnWriteArrayList<>());
        }

        @Override
        public void push(Request request) {
            got.add(request);
        }

        @Override
        public void notify(PlayerId playerId, List<?> notification) {
            throw new AssertionError("status and serverstatus are no plain subscriptions");
        }
    }

    private static Request status(PlayerId id, String subscribe) {
        Player player = mock(Player.class);
        when(player.id()).thenReturn(id);
        Map<String, Object> params = new HashMap<>();
        params.put("subscribe", subscribe);
        return new Request(player, Operation.of("status", true), params);
    }

    @Test
    void eachServerStatusSubscriptionGetsItsOwnAnswer_notThoseOfTheOthers() throws InterruptedException {
        // each subscription has its language and parameters (e.g. a German WebUI, an English Radio)
        RequestManager requests = mock(RequestManager.class);
        StatusPushes pushes = new StatusPushes(requests, null, null);
        Request german = new Request(null, Operation.of("serverstatus", true), new HashMap<>());
        german.setLanguage(new Language("DE"));
        Request english = new Request(null, Operation.of("serverstatus", true), new HashMap<>());
        english.setLanguage(Language.EN);
        Target a = new Target("a", "/a/slim/serverstatus"), b = new Target("b", "/b/slim/serverstatus");
        pushes.subscribe(a, german, "0");
        pushes.subscribe(b, english, "0");

        pushes.on(new PlayerEvent.PowerChanged(P, true));
        Thread.sleep(600);

        verify(requests, times(2)).execute(any());
        assertThat(a.got()).singleElement().extracting(Request::getLanguage).isEqualTo(new Language("DE"));
        assertThat(b.got()).singleElement().extracting(Request::getLanguage).isEqualTo(Language.EN);
        pushes.shutdown();
    }

    /**
     * Each push runs a fresh request made from the subscription's — the parameters and context of the stored one,
     * its own results; the stored one is never run, so pushes from different threads share nothing
     */
    @Test
    void eachPushRunsAFreshRequest_theStoredOneStaysUntouched() throws InterruptedException {
        RequestManager requests = mock(RequestManager.class);
        doAnswer(call -> {
            call.<Request>getArgument(0).addResult("pushed", true);
            return null;
        }).when(requests).execute(any());
        StatusPushes pushes = new StatusPushes(requests, null, null);
        Request stored = new Request(null, Operation.of("serverstatus", true), new HashMap<>(Map.of("prefs", "x")));
        stored.setLanguage(new Language("DE"));
        Target target = new Target("a", "/a/slim/serverstatus");
        pushes.subscribe(target, stored, "0");

        pushes.on(new PlayerEvent.PowerChanged(P, true));
        Thread.sleep(600);
        pushes.on(new PlayerEvent.PowerChanged(P, false));
        Thread.sleep(600);

        assertThat(target.got()).hasSize(2).doesNotContain(stored).allSatisfy(pushed -> {
            assertThat(pushed.getParam("prefs")).isEqualTo("x");
            assertThat(pushed.getLanguage()).isEqualTo(new Language("DE"));
            assertThat(pushed.getResults()).containsOnlyKeys("pushed");
        });
        assertThat(target.got().get(0)).isNotSameAs(target.got().get(1));
        assertThat(stored.getResults()).isEmpty();
        pushes.shutdown();
    }

    /** A change of each player, then the time for its status push */
    private static void newSongs(StatusPushes pushes) throws InterruptedException {
        pushes.on(new PlayerEvent.NewSong(P, 1));
        pushes.on(new PlayerEvent.NewSong(TOUCH, 1));
        Thread.sleep(600);
    }

    /** Perl: %subscribers{$cnxid}{status}{$clientid} — Squeezer subscribes the status of every player on one client */
    @Test
    void oneOwnerKeepsTheStatusOfEveryPlayer_aChannelOrTheOwnerEnds() throws InterruptedException {
        StatusPushes pushes = new StatusPushes(mock(RequestManager.class), null, null);
        Target abcP = new Target("abc", "/abc/slim/playerstatus/" + P);
        Target abcTouch = new Target("abc", "/abc/slim/playerstatus/" + TOUCH);
        Target cli = new Target("cli:1", null);
        pushes.subscribe(abcP, status(P, "0"), "0");
        pushes.subscribe(abcTouch, status(TOUCH, "0"), "0");
        pushes.subscribe(cli, status(P, "0"), "0");
        newSongs(pushes);
        assertThat(List.of(abcP.got().size(), abcTouch.got().size(), cli.got().size())).containsExactly(1, 1, 1);

        pushes.unsubscribe("abc", sub -> ((Target) sub.target()).channel().endsWith(P.value()));
        newSongs(pushes);
        assertThat(List.of(abcP.got().size(), abcTouch.got().size(), cli.got().size())).containsExactly(1, 2, 2);

        pushes.unsubscribeAll("cli:1");
        newSongs(pushes);
        assertThat(List.of(abcP.got().size(), abcTouch.got().size(), cli.got().size())).containsExactly(1, 3, 2);
        pushes.shutdown();
    }

    /** Perl: registerAutoExecute — the same query of the same owner and player replaces the old one; '-' cancels */
    @Test
    void aNewSubscriptionReplacesTheOld_dashCancels() throws InterruptedException {
        StatusPushes pushes = new StatusPushes(mock(RequestManager.class), null, null);
        Target cli = new Target("cli:1", null);
        Request first = status(P, "0"), second = status(P, "30");
        pushes.subscribe(cli, first, "0");
        pushes.subscribe(cli, second, "30");
        newSongs(pushes);
        assertThat(cli.got()).singleElement().extracting(pushed -> pushed.getParam("subscribe")).isEqualTo("30");

        pushes.subscribe(cli, status(P, "-"), "-");
        newSongs(pushes);
        assertThat(cli.got()).hasSize(1);
        pushes.shutdown();
    }

    /** Perl: registerAutoExecute($timeout) with $timeout &gt; 0 — the answer every timeout seconds */
    @Test
    void subscribeNPushesEveryNSeconds() throws InterruptedException {
        StatusPushes pushes = new StatusPushes(mock(RequestManager.class), null, null);
        Target cli = new Target("cli:1", null);
        pushes.subscribe(cli, status(P, "0.05"), "0.05");
        Thread.sleep(400);
        pushes.unsubscribeAll("cli:1");
        int pushed = cli.got().size();
        assertThat(pushed).isGreaterThanOrEqualTo(3);
        Thread.sleep(200);
        assertThat(cli.got()).hasSize(pushed);
        pushes.shutdown();
    }

    /**
     * Perl serverstatusQuery_filter reads the params of its own request: a player pref reaches only the subscription
     * with a playerprefs: list (Squeezer), not the others (WebUI, SqueezePlay); a power change reaches all
     */
    @Test
    void aPlayerPrefPushesOnlyTheServerStatusWithPlayerprefs_powerPushesAll() throws InterruptedException {
        PlayerPrefs prefs = mock(PlayerPrefs.class);
        when(prefs.changed(any())).thenReturn(Set.of("digitalVolumeControl"));
        StatusPushes pushes = new StatusPushes(mock(RequestManager.class), null, prefs);
        Map<String, Object> withPrefs = new HashMap<>();
        withPrefs.put("playerprefs", "playername,digitalVolumeControl");
        Request squeezer = new Request(null, Operation.of("serverstatus", true), withPrefs);
        Request webui = new Request(null, Operation.of("serverstatus", true), new HashMap<>());
        Target toSqueezer = new Target("sq", "/sq/slim/serverstatus"), toWebui = new Target("ui", "/ui/slim/serverstatus");
        pushes.subscribe(toSqueezer, squeezer, "0");
        pushes.subscribe(toWebui, webui, "0");

        pushes.on(new SettingsChanged.PerPlayer<>(P, null, null, null));
        Thread.sleep(600);
        assertThat(toSqueezer.got()).hasSize(1);
        assertThat(toWebui.got()).isEmpty();

        pushes.on(new PlayerEvent.PowerChanged(P, true));
        Thread.sleep(600);
        assertThat(toSqueezer.got()).hasSize(2);
        assertThat(toWebui.got()).hasSize(1);
        pushes.shutdown();
    }

    /**
     * The name is in players_loop: its change reaches every serverstatus, also as playerpref playername (the WebUI's
     * settings; Unlike Perl: Perl only for the command name) — and the player's own status
     */
    @Test
    void aNewNamePushesEveryServerStatusAndThePlayersStatus() throws InterruptedException {
        PlayerPrefs prefs = mock(PlayerPrefs.class);
        when(prefs.changed(any())).thenReturn(Set.of("playername"));
        StatusPushes pushes = new StatusPushes(mock(RequestManager.class), null, prefs);
        Request webui = new Request(null, Operation.of("serverstatus", true), new HashMap<>());
        Target toWebui = new Target("ui", "/ui/slim/serverstatus");
        pushes.subscribe(toWebui, webui, "0");
        Target toStatus = new Target("ui", "/ui/slim/playerstatus/" + P.value());
        pushes.subscribe(toStatus, status(P, "0"), "0");

        pushes.on(new SettingsChanged.PerPlayer<>(P, null, null, null));
        Thread.sleep(600);
        assertThat(toWebui.got()).hasSize(1);
        assertThat(toStatus.got()).hasSize(1);
        pushes.shutdown();
    }

    /** A slower event (VolumeChanged, 2000ms) right after a fast one (NewSong, 300ms) must not delay the 300ms push */
    @Test
    void slowerEventDoesNotDelayPendingEarlierStatusPush() throws InterruptedException {
        StatusPushes pushes = new StatusPushes(mock(RequestManager.class), null, null);
        Target target = new Target("ui", "/ui/slim/playerstatus/" + P.value());
        pushes.subscribe(target, status(P, "0"), "0");

        pushes.on(new PlayerEvent.NewSong(P, 1));
        pushes.on(new PlayerEvent.VolumeChanged(P, 50));

        Thread.sleep(700);
        assertThat(target.got()).hasSize(1);
        pushes.shutdown();
    }

    /** Identical status subscriptions on the same player and language share one request execution */
    @Test
    void identicalStatusSubscriptionsShareOneSnapshotExecution() throws InterruptedException {
        RequestManager requests = mock(RequestManager.class);
        doAnswer(call -> {
            call.<Request>getArgument(0).addResult("mode", "play");
            return null;
        }).when(requests).execute(any());
        StatusPushes pushes = new StatusPushes(requests, null, null);

        Target first = new Target("ui1", "/ui1/slim/playerstatus/" + P.value());
        Target second = new Target("ui2", "/ui2/slim/playerstatus/" + P.value());
        pushes.subscribe(first, status(P, "0"), "0");
        pushes.subscribe(second, status(P, "0"), "0");

        pushes.on(new PlayerEvent.NewSong(P, 1));
        Thread.sleep(600);

        verify(requests, times(1)).execute(any());
        assertThat(first.got()).singleElement().satisfies(r -> assertThat(r.getResults()).containsEntry("mode", "play"));
        assertThat(second.got()).singleElement().satisfies(r -> assertThat(r.getResults()).containsEntry("mode", "play"));
        assertThat(first.got().getFirst()).isNotSameAs(second.got().getFirst());
        pushes.shutdown();
    }
}
