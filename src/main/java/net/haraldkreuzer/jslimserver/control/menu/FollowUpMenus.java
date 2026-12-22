package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.control.dispatch.ClientConnection;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The menu tree of one info menu kind that each connection browses into: a client asks for the menu of its subject
 * (album_id:…), then for the entries below it with item_id only (Perl: tie my %cachedFeed, 'Tie::Cache::LRU', 2 —
 * keyed by $request->connectionID). A request without a connection has no tree to come back to.
 * <p>
 * Unlike Perl: Perl keeps the trees of the last 2 connections, a third controller browsing at the
 * same time pushes out the first; Java keeps {@value #CONNECTIONS}.
 */
final class FollowUpMenus {

    static final int CONNECTIONS = 16;

    private final Map<ClientConnection, DisplayEntry.Folder> menus = new LinkedHashMap<>(CONNECTIONS, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ClientConnection, DisplayEntry.Folder> eldest) {
            return size() > CONNECTIONS;
        }
    };

    /** Remembers the menu the connection asked for last (nothing without a connection) */
    synchronized void remember(ClientConnection connection, DisplayEntry.Folder menu) {
        if (connection != null) menus.put(connection, menu);
    }

    /** The menu the connection asked for last */
    synchronized Optional<DisplayEntry.Folder> last(ClientConnection connection) {
        return connection != null ? Optional.ofNullable(menus.get(connection)) : Optional.empty();
    }
}
