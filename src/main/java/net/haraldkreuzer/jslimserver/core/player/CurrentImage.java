package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;

/** The image of what a player plays now (Perl: Web::Graphics, /music/current/cover) */
public sealed interface CurrentImage {

    /** A track of the library with its cover */
    record Cover(String coverId) implements CurrentImage {
    }

    /**
     * A remote entry with an image (Perl: the cover of getMetadataFor; see {@link RemoteTitles#image})
     *
     * @param image an external URL or a path of the server's files (html/images/radio.png)
     */
    record Remote(String image) implements CurrentImage {
    }

    /**
     * No image: no entry, a track without cover, a remote entry without image
     *
     * @param remote the entry is remote (the generic radio image instead of the generic cover)
     */
    record None(boolean remote) implements CurrentImage {
    }
}
