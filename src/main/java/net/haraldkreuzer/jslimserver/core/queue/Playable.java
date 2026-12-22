package net.haraldkreuzer.jslimserver.core.queue;

import net.haraldkreuzer.jslimserver.core.library.UrlKind;

import java.util.Optional;

/**
 * What can be played or kept — what a screen has selected (Perl: what favorites_add reads from the mode — a list entry,
 * the browsed song, the track, the url and title, an XMLBrowser item) or an entry of the queue
 * (core.player.Playback#playable): a preset or a favorite is saved from it.
 *
 * @param kind   Perl: the type — audio, playlist or link
 * @param parser Perl: the parser of an XMLBrowser item (podcasts, OPML)
 * @param image  the picture of the entry, e.g. a station's logo: an external URL or a path of the server's files
 */
public record Playable(String url, String title, UrlKind kind, Optional<String> parser, Optional<String> image) {

    /** Perl: $type || 'audio' */
    public static Playable audio(String url, String title) {
        return audio(url, title, Optional.empty());
    }

    /** An audio entry with its picture */
    public static Playable audio(String url, String title, Optional<String> image) {
        return new Playable(url, title, UrlKind.AUDIO, Optional.empty(), image);
    }
}
