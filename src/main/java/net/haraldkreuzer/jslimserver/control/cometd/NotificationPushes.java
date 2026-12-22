package net.haraldkreuzer.jslimserver.control.cometd;

import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayNotified;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Displays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.control.dispatch.MenuStatusSink;
import net.haraldkreuzer.jslimserver.control.dispatch.PushTarget;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The pushes of the subscriptions that are notifications, not queries run again by a change: menustatus (a plain
 * subscription, Perl Request::subscribe in Web/Cometd.pm handleRequest with $subCallbacks{$response}) and
 * displaystatus (Perl displaystatusQuery with registerAutoExecute and displaystatusQuery_filter). The counterpart of
 * {@link StatusPushes}; the transport (Cometd, later the CLI) only gives the targets.
 * <p>
 * The displaystatus subscriptions decide the notifyLevel of each player's display: 1 while the player has one, 0
 * after the last one ended (Perl: the cleanup of registerAutoExecute with hasSubscribers).
 */
@Component
public class NotificationPushes implements MenuStatusSink {

    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationPushes.class);
    /** Perl: the type of a displaynotify of a brief message */
    private static final String SHOWBRIEFLY = "showbriefly";

    /** A menustatus subscription: its target and the players it follows */
    public record MenuStatus(PushTarget target, Follows follows) {}

    /**
     * The players a menustatus subscription follows (Perl: the $mac of the plain subscription — "return unless $mac
     * eq $request->client->id" if both have a player). A notification about no player reaches every subscription.
     */
    public sealed interface Follows {

        /** Whether a notification about the player (null: about none) reaches the subscription */
        boolean takes(PlayerId about);

        /** Without $mac: every player */
        record Every() implements Follows {
            @Override
            public boolean takes(PlayerId about) {
                return true;
            }
        }

        /** The player of $mac, also one that has not said HELO yet (SqueezePlay subscribes before) */
        record One(PlayerId player) implements Follows {
            @Override
            public boolean takes(PlayerId about) {
                return about == null || about.equals(player);
            }
        }

        /** A $mac that is no player id: no player has it, only the notifications about none reach it (as in Perl) */
        record NoPlayer() implements Follows {
            @Override
            public boolean takes(PlayerId about) {
                return about == null;
            }
        }

        /** The boundary where the $mac of the subscription comes in */
        static Follows ofMac(String mac) {
            if (mac == null || mac.isEmpty()) return new Every();
            return PlayerId.isValid(mac) ? new One(PlayerId.of(mac)) : new NoPlayer();
        }
    }

    /**
     * A displaystatus subscription: its target, the player, the type of subscribe: (showbriefly, update, bits, all)
     * and the request whose results each push carries (Perl: the request with its privateData)
     */
    public record DisplayStatus(PushTarget target, PlayerId player, String type, Request request) {
        static String key(String owner, PlayerId player) {
            return owner + "|" + player.value();
        }
    }

    private final Displays displays;

    /** Perl: $subCallbacks{$response} — one per target (Cometd: client and response channel) */
    private final Map<PushTarget, MenuStatus> menuStatus = new ConcurrentHashMap<>();

    /** Perl: $subscribers{$cnxid}{displaystatus}{$clientid} — one per owner and player */
    private final Map<String, DisplayStatus> displayStatus = new ConcurrentHashMap<>();

    public NotificationPushes(Displays displays) {
        this.displays = displays;
    }

    // =================================================================================================================
    // Subscriptions
    // =================================================================================================================

    /** Perl: Request::subscribe($callback, ['menustatus']) — a new one of the same target replaces the old one */
    public void subscribeMenuStatus(PushTarget target, Follows follows) {
        menuStatus.put(target, new MenuStatus(target, follows));
    }

    /**
     * Perl: displaystatusQuery, the branch of a new subscription — registerAutoExecute (replacing one of the same
     * owner and player) and the notifyLevel of the player's display.
     * <p>
     * update/bits are not implemented. The subscription is taken, the level is that of
     * showbriefly: every subscription gets the showbriefly notifications its type lets through (all), none gets
     * update or bits.
     */
    public void subscribeDisplayStatus(PushTarget target, Request request) {
        PlayerId player = request.getPlayerId();
        if (player == null) return;   // Perl: displaystatus needs a client (the dispatch rejects it before)
        // without subscribe: Java subscribes showbriefly (Perl would take it as a plain subscription; no client sends it)
        String type = request.getParam("subscribe") != null ? request.getParam("subscribe") : "showbriefly";
        displayStatus.put(DisplayStatus.key(target.owner(), player),
                new DisplayStatus(target, player, type, request));
        refreshNotifyLevel(player);
    }

    /** The subscriptions of an owner whose target matches (e.g. an unsubscribed Cometd channel) end */
    public void unsubscribe(String owner, Predicate<PushTarget> which) {
        menuStatus.keySet().removeIf(target -> target.owner().equals(owner) && which.test(target));
        Set<PlayerId> ended = new HashSet<>();
        displayStatus.values().removeIf(sub -> {
            if (!sub.target().owner().equals(owner) || !which.test(sub.target())) return false;
            ended.add(sub.player());
            return true;
        });
        // Perl: the cleanup — "last listener - suppressing display notify"
        ended.forEach(this::refreshNotifyLevel);
    }

    /**
     * Perl: notifyLevel(1) at a subscription, notifyLevel(0) when hasSubscribers is false — the level is read in the
     * player's mailbox from the subscriptions as they are then, so changes from several threads need no order
     */
    private void refreshNotifyLevel(PlayerId player) {
        displays.refreshNotifyLevel(player, () -> hasDisplayStatus(player) ? 1 : 0);
    }

    private boolean hasDisplayStatus(PlayerId player) {
        return displayStatus.values().stream().anyMatch(sub -> sub.player().equals(player));
    }

    /** Perl: unregisterAutoExecute of a connection — every subscription of the owner ends (it is gone) */
    public void unsubscribeAll(String owner) {
        unsubscribe(owner, target -> true);
    }

    // =================================================================================================================
    // menustatus — Perl: _notifyJive → notifyFromArray(['menustatus', $menu, $action, $id])
    // =================================================================================================================

    /**
     * The notification to every menustatus subscription of the player (Perl: the callback of the plain subscription
     * — "return unless $mac eq $request->client->id" if both have a player).
     *
     * @param about the player the notification is about; null: none (Perl: no client), it reaches every subscription
     */
    @Override
    public void pushMenuStatus(PlayerId about, List<Object> notification) {
        for (MenuStatus sub : menuStatus.values()) {
            if (sub.follows().takes(about)) sub.target().notify(about, notification);
        }
    }

    // =================================================================================================================
    // displaystatus — Perl: Display::notify → displaystatusQuery_filter → __autoexecute → displaystatusQuery
    // =================================================================================================================

    /**
     * The display reports in its player's mailbox (Display: used only there), and a subscription belongs to one
     * player: its request is only ever filled and pushed by that mailbox, one notification after the other.
     */
    @EventListener
    public void on(DisplayNotified event) {
        PlayerId player = event.playerId();
        for (DisplayStatus sub : displayStatus.values()) {
            // Perl displaystatusQuery_filter: "abort if not about us"
            if (!sub.player().equals(player)) continue;
            // check displaynotify type against subscription ('showbriefly', 'update', 'bits', 'all') — the display
            // reports only showbriefly
            if (!typeMatches(sub.type(), SHOWBRIEFLY)) continue;
            // display forwarding is suppressed for this subscriber source (the jive format)
            DisplayParts parts = event.parts();
            if (parts.popup instanceof Popup.None) continue;
            Request request = sub.request();
            try {
                request.clearResults();
                request.addResult("type", SHOWBRIEFLY);
                request.addResult("display", JivePopups.display(parts, event.durationMs()));
                sub.target().push(request);
            } catch (Exception e) {
                LOGGER.error("displaystatus push to {} failed: {}", sub.target().owner(), e.getMessage(), e);
            }
        }
    }

    /** Perl displaystatusQuery_filter: $subs eq $type || ($subs eq 'bits' && $type ne 'showbriefly') || $subs eq 'all' */
    static boolean typeMatches(String subscribed, String type) {
        return subscribed.equals(type) || ("bits".equals(subscribed) && !"showbriefly".equals(type))
                || "all".equals(subscribed);
    }
}
