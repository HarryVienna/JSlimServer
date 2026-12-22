package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.streaming.HttpProtocol;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/**
 * The stations of the directory as URLs {@code radiobrowser://<stationuuid>} (Perl: the protocol handler of a
 * radio plugin): a favorite or an alarm keeps the station, not a stream URL that may move. Played, it becomes the
 * station's current stream URL, and the click is counted as the operator asks.
 * <p>
 * fetchUrl runs while the song is resolved, off the player's mailbox: the URL comes from the lists already read; only
 * a station not seen since the start (a favorite after a restart) is asked of the directory.
 */
@Component
@ConditionalOnPlugin(value = RadioBrowserPlugin.ID, enabledByDefault = RadioBrowserPlugin.ENABLED_BY_DEFAULT)
public class RadioBrowserProtocol implements ProtocolHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(RadioBrowserProtocol.class);

    static final String PROTOCOL = "radiobrowser";
    private static final String PREFIX = PROTOCOL + "://";

    private final RadioBrowserClient client;
    private final Translations translations;

    public RadioBrowserProtocol(RadioBrowserClient client, Translations translations) {
        this.client = client;
        this.translations = translations;
    }

    /** The station plays as an HTTP stream: its metadata as the HTTP handler gives it (Perl: getMetadataFor) */
    @Override
    public Optional<RemoteMetadata> metadata(RemoteMetadata.Source source) {
        return Optional.of(HttpProtocol.streamMetadata(source, translations));
    }

    /** the URL of a station */
    public static String url(String uuid) {
        return PREFIX + uuid;
    }

    @Override
    public Set<String> protocols() {
        return Set.of(PROTOCOL);
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public String fetchUrl(String url) {
        String uuid = url.startsWith(PREFIX) ? url.substring(PREFIX.length()) : url;
        try {
            String stream = client.streamUrl(uuid).orElseThrow(() -> new IllegalStateException("unknown station"));
            client.countClick(uuid);
            return stream;
        } catch (RuntimeException e) {
            // the resolver reports the URL it cannot open; the player shows the stream as failed
            LOGGER.warn("Radio Browser station {}: {}", uuid, e.getMessage());
            return url;
        }
    }
}
