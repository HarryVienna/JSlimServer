package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayNotified;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Displays;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.PushTarget;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The menustatus and displaystatus subscriptions: one per target or per owner and player, the notifyLevel of the
 * player's display from all subscriptions, set in its mailbox (Perl: displaystatusQuery, displaystatusQuery_filter,
 * Request::subscribe in Web/Cometd.pm).
 */
class NotificationPushesTest {

    private static final PlayerId P = PlayerId.of("00:04:20:2b:05:91");
    private static final PlayerId TOUCH = PlayerId.of("00:04:20:23:1a:4b");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Displays displays = new Displays(players, mock(PlayerSettingsService.class), mailboxes, event -> { },
            TestTexts.TRANSLATIONS);
    private final NotificationPushes pushes = new NotificationPushes(displays);

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    /** A target that records what it got: the requests' results at the time and the notifications */
    private record Target(String owner, String channel, List<Map<String, Object>> results,
                          List<List<?>> notifications) implements PushTarget {
        Target(String owner, String channel) {
            this(owner, channel, new CopyOnWriteArrayList<>(), new CopyOnWriteArrayList<>());
        }

        @Override
        public void push(Request request) {
            results.add(Map.copyOf(request.getResults()));
        }

        @Override
        public void notify(PlayerId playerId, List<?> notification) {
            notifications.add(notification);
        }

        /** Equal for the same owner and channel, like the Cometd target (not by what it got: it is a map key) */
        @Override
        public boolean equals(Object other) {
            return other instanceof Target t && t.owner.equals(owner) && Objects.equals(t.channel, channel);
        }

        @Override
        public int hashCode() {
            return Objects.hash(owner, channel);
        }
    }

    /** A connected Squeezebox2 with its display */
    private Display connect(PlayerId id) {
        Player player = players.connect(id, TestDevice.silent(), DeviceProfiles.of(4, 137, id, ""), "137");
        return displays.attach(player);
    }

    private int level(PlayerId id, Display display) throws Exception {
        // behind every level queued for the mailbox before
        return mailboxes.of(id).call(display::getNotifyLevel);
    }

    private Request displayStatus(PlayerId id, String subscribe) {
        Map<String, Object> params = new HashMap<>();
        params.put("subscribe", subscribe);
        return new Request(players.of(id).orElseThrow(), Operation.of("displaystatus", true), params);
    }

    private static DisplayNotified showBriefly(PlayerId id, String text) {
        return new DisplayNotified(id, DisplayParts.of(text, ""), 3000);
    }

    @Test
    void oneSessionWithTwoPlayers_getsTheShowbrieflyOfBoth() throws Exception {
        Display p = connect(P), touch = connect(TOUCH);
        Target toP = new Target("abc", "/abc/slim/displaystatus/" + P.value());
        Target toTouch = new Target("abc", "/abc/slim/displaystatus/" + TOUCH.value());
        pushes.subscribeDisplayStatus(toP, displayStatus(P, "showbriefly"));
        pushes.subscribeDisplayStatus(toTouch, displayStatus(TOUCH, "showbriefly"));

        pushes.on(showBriefly(P, "Volume 30"));
        pushes.on(showBriefly(TOUCH, "Paused"));

        assertThat(level(P, p)).isEqualTo(1);
        assertThat(level(TOUCH, touch)).isEqualTo(1);
        assertThat(toP.results()).singleElement().satisfies(r -> {
            assertThat(r.get("type")).isEqualTo("showbriefly");
            assertThat(r.get("display")).isEqualTo(Map.of("text", List.of("Volume 30", "")));
        });
        assertThat(toTouch.results()).singleElement()
                .satisfies(r -> assertThat(r.get("display")).isEqualTo(Map.of("text", List.of("Paused", ""))));
    }

    @Test
    void theLevelIsZeroAfterTheLastSubscriptionEnded_notBefore() throws Exception {
        Display p = connect(P);
        Target abc = new Target("abc", "/abc/slim/displaystatus"), def = new Target("def", "/def/slim/displaystatus");
        pushes.subscribeDisplayStatus(abc, displayStatus(P, "showbriefly"));
        pushes.subscribeDisplayStatus(def, displayStatus(P, "all"));
        assertThat(level(P, p)).isEqualTo(1);

        pushes.unsubscribe("abc", target -> ((Target) target).channel().equals("/abc/slim/displaystatus"));
        assertThat(level(P, p)).isEqualTo(1);

        pushes.unsubscribeAll("def");
        assertThat(level(P, p)).isZero();
        pushes.on(showBriefly(P, "x"));
        assertThat(abc.results()).isEmpty();
        assertThat(def.results()).isEmpty();
    }

    /** Perl: registerAutoExecute — the same owner and player replace the old subscription */
    @Test
    void theSameOwnerAndPlayerReplaceTheSubscription() throws Exception {
        Display p = connect(P);
        Target first = new Target("abc", "/abc/slim/displaystatus/1");
        Target second = new Target("abc", "/abc/slim/displaystatus/2");
        pushes.subscribeDisplayStatus(first, displayStatus(P, "showbriefly"));
        pushes.subscribeDisplayStatus(second, displayStatus(P, "showbriefly"));

        pushes.on(showBriefly(P, "x"));

        assertThat(first.results()).isEmpty();
        assertThat(second.results()).hasSize(1);
        // ending the replaced one's channel ends nothing: the level stays
        pushes.unsubscribe("abc", target -> target.equals(first));
        assertThat(level(P, p)).isEqualTo(1);
    }

    /** update/bits are not implemented — all gets the showbriefly, update and bits get nothing */
    @Test
    void theTypeOfTheSubscriptionFiltersTheNotification() {
        connect(P);
        Target all = new Target("a", "/a"), update = new Target("u", "/u"), bits = new Target("b", "/b");
        pushes.subscribeDisplayStatus(all, displayStatus(P, "all"));
        pushes.subscribeDisplayStatus(update, displayStatus(P, "update"));
        pushes.subscribeDisplayStatus(bits, displayStatus(P, "bits"));

        pushes.on(showBriefly(P, "x"));
        // the device only: no forwarding to jive
        pushes.on(new DisplayNotified(P, DisplayParts.ofPhysicalOnly("y"), 0));

        assertThat(all.results()).hasSize(1);
        assertThat(update.results()).isEmpty();
        assertThat(bits.results()).isEmpty();
    }

    @Test
    void menustatus_eachTargetOfASessionGetsItsPlayer_withoutPlayerEveryOne() {
        Target toP = new Target("abc", "/abc/slim/menustatus/" + P.value());
        Target toTouch = new Target("abc", "/abc/slim/menustatus/" + TOUCH.value());
        Target toAll = new Target("cli:1", null);
        Target toName = new Target("def", "/def/slim/menustatus/kitchen");
        pushes.subscribeMenuStatus(toP, NotificationPushes.Follows.ofMac(P.value()));
        pushes.subscribeMenuStatus(toTouch, NotificationPushes.Follows.ofMac(TOUCH.value()));
        pushes.subscribeMenuStatus(toAll, NotificationPushes.Follows.ofMac(""));
        // Perl: a $mac that is no player's id ("return unless $mac eq $request->client->id") — only what is about none
        pushes.subscribeMenuStatus(toName, NotificationPushes.Follows.ofMac("Kitchen"));

        List<Object> forP = List.of("menustatus", List.of(), "add", P.value());
        List<Object> forEveryone = List.of("menustatus", List.of(), "remove", "all");
        pushes.pushMenuStatus(P, forP);
        pushes.pushMenuStatus(null, forEveryone);

        assertThat(toP.notifications()).containsExactly(forP, forEveryone);
        assertThat(toTouch.notifications()).containsExactly(forEveryone);
        assertThat(toAll.notifications()).containsExactly(forP, forEveryone);
        assertThat(toName.notifications()).containsExactly(forEveryone);
        pushes.unsubscribe("def", target -> true);

        pushes.unsubscribe("abc", target -> target.equals(toP));
        pushes.pushMenuStatus(null, forEveryone);
        assertThat(toP.notifications()).hasSize(2);
        assertThat(toTouch.notifications()).hasSize(2);
        assertThat(toAll.notifications()).hasSize(3);
        assertThat(toName.notifications()).hasSize(1);
    }
}
