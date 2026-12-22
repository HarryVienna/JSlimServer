package net.haraldkreuzer.jslimserver.core.streaming;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A stream from the network (Perl: Slim::Player::Protocols::HTTP, HTTPS): {@link SourceResolver} resolves it, the
 * server reads it for the player (proxy over /stream).
 */
@Component
public class HttpProtocol implements ProtocolHandler {

    static final String ICON = "html/images/radio.png";

    private static final Pattern DASH = Pattern.compile(" - ");

    private final Translations translations;

    public HttpProtocol(Translations translations) {
        this.translations = translations;
    }

    @Override
    public Set<String> protocols() {
        return Set.of("http", "https");
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    /** Perl: Protocols::HTTP getIcon (the radio directories bring their own icons) */
    @Override
    public Optional<String> icon() {
        return Optional.of(ICON);
    }

    /**
     * Perl: Protocols::HTTP getMetadataFor for a radio stream — the current title as "Artist - Title" if it has
     * exactly one " - ", the image of the entry else the radio icon, the type "MP3 Radio" (in the client's language).
     * Not ported: the metadata providers of plugins, WMA metadata, the cover of ID3 tags in a stream.
     */
    @Override
    public Optional<RemoteMetadata> metadata(RemoteMetadata.Source source) {
        return Optional.of(streamMetadata(source, translations));
    }

    /** Perl: Protocols::HTTP getMetadataFor — also for the handlers whose URLs become an HTTP stream */
    public static RemoteMetadata streamMetadata(RemoteMetadata.Source source, Translations translations) {
        String artist = null;
        String title = source.currentTitle();
        if (title != null && DASH.matcher(title).results().count() == 1) {
            // Perl: ($artist, $title) = split /\s+-\s+/, $currentTitle
            String[] parts = title.split("\\s+-\\s+");
            artist = parts[0].isEmpty() ? null : parts[0];
            title = parts.length > 1 ? parts[1] : null;
        }
        // Perl: uc($track->content_type) . ' ' . cstring($client, 'RADIO'); unknown before the stream was opened
        String type = source.contentType() != null
                ? source.contentType().toUpperCase(Locale.ROOT) + " " + translations.text("RADIO") : null;
        return new RemoteMetadata(artist, title, null, source.image() != null ? source.image() : ICON, type,
                source.bitrate());
    }
}
