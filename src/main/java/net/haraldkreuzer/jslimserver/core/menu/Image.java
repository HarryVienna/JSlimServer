package net.haraldkreuzer.jslimserver.core.menu;

/** The picture of an entry; a renderer makes its client's keys from it (Perl: icon, image, artwork_track_id). */
public sealed interface Image {

    /** Where the picture is: an external URL or a path of the server's files (Perl: the image of an item) */
    String path();

    /** The cover of a track of the library, by its cover id (Perl: artwork_track_id, music/&lt;id&gt;/cover) */
    record Cover(String coverId) implements Image {
        @Override
        public String path() {
            return "music/" + coverId + "/cover";
        }
    }

    /** A picture somewhere else (Perl: artwork_url) */
    record Url(String url) implements Image {
        @Override
        public String path() {
            return url;
        }
    }

    /** An icon of the server (Perl: icon, e.g. html/images/albums.png) */
    record Icon(String path) implements Image {
    }
}
