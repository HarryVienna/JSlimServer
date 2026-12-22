package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;

import java.util.List;

/**
 * Push destination for {@code menustatus} notifications emitted by menu components and delivered over active
 * subscriptions (Cometd / CLI).
 */
@FunctionalInterface
public interface MenuStatusSink {

    /**
     * Pushes a {@code menustatus} notification for the given player ({@code null} reaches every subscription).
     */
    void pushMenuStatus(PlayerId about, List<Object> notification);
}
