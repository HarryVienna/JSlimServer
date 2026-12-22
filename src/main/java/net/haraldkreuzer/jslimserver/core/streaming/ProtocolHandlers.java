package net.haraldkreuzer.jslimserver.core.streaming;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The table of the protocols the server plays (Perl: Slim::Player::ProtocolHandlers): every {@link ProtocolHandler}
 * bean registers its protocols.
 * <p>
 * The handlers come through an {@link ObjectProvider} like the other extension points: some of them
 * (line in, digital in, Random Mix) need the player control, which needs this table through the playlists. The table
 * is made at its first use, at the latest when all singletons are made, so that two handlers of one protocol still
 * stop the start.
 */
@Component
public class ProtocolHandlers implements SmartInitializingSingleton {

    private static final Pattern PROTOCOL = Pattern.compile("^([a-zA-Z0-9\\-]+):");

    private final ObjectProvider<ProtocolHandler> provider;
    private volatile Map<String, ProtocolHandler> handlers;

    public ProtocolHandlers(ObjectProvider<ProtocolHandler> provider) {
        this.provider = provider;
    }

    @Override
    public void afterSingletonsInstantiated() {
        handlers();
    }

    private Map<String, ProtocolHandler> handlers() {
        Map<String, ProtocolHandler> table = handlers;
        if (table == null) {
            synchronized (this) {
                table = handlers;
                if (table == null) {
                    table = new HashMap<>();
                    for (ProtocolHandler handler : provider) {
                        for (String protocol : handler.protocols()) {
                            ProtocolHandler before = table.putIfAbsent(protocol, handler);
                            if (before != null) {
                                throw new IllegalStateException(
                                        "Protocol " + protocol + " has two handlers: " + before + ", " + handler);
                            }
                        }
                    }
                    handlers = table;
                }
            }
        }
        return table;
    }

    /** The protocol of a URL in lower case, null if it has none */
    public static String protocol(String url) {
        if (url == null) return null;
        Matcher m = PROTOCOL.matcher(url);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /** Perl: ProtocolHandlers->handlerForURL($url) */
    public Optional<ProtocolHandler> handlerFor(String url) {
        String protocol = protocol(url);
        return protocol != null ? Optional.ofNullable(handlers().get(protocol)) : Optional.empty();
    }

    /** Perl: Slim::Music::Info::isURL — the URL has a protocol with a handler */
    public boolean isURL(String url) {
        return handlerFor(url).isPresent();
    }

    /** Perl: Slim::Music::Info::isRemoteURL — the URL has a handler that is not local (tmp counts as remote) */
    public boolean isRemoteURL(String url) {
        return handlerFor(url).filter(h -> !h.isLocal()).isPresent();
    }

    /**
     * Perl: iconForURL for a remote URL — the image of its handler; html/images/radio.png (the HTTP handler's) if it
     * has none
     */
    public String remoteIcon(String url) {
        return icon(url).orElse(HttpProtocol.ICON);
    }

    /** Perl: $handler->getMetadataFor cover — the image of the URL's handler; empty if it has none (linein:) */
    public Optional<String> icon(String url) {
        return handlerFor(url).flatMap(ProtocolHandler::icon);
    }

    /** Perl: $handler->isRemote for the handler of the URL — the server reads it over the network */
    public boolean isRemote(String url) {
        return handlerFor(url).filter(ProtocolHandler::isRemote).isPresent();
    }

    /** Resolves a bookmarkable replacement (URL, title, image) for a session-bound URL, if its handler supplies one. */
    public Optional<ProtocolHandler.Bookmark> bookmark(String url) {
        return handlerFor(url).flatMap(h -> h.bookmark(url));
    }
}
