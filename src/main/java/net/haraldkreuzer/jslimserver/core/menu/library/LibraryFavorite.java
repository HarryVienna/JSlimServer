package net.haraldkreuzer.jslimserver.core.menu.library;

import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryEntry;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.LibraryObject;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.queue.Playable;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * What a preset of an entry of My Music keeps (Perl: the favorites_url of the items of Slim::Menu::BrowseLibrary, read
 * by XMLBrowser _favoritesParams and by Slim::Buttons::Common 'favorites' add — favorites_url || play || url, the
 * name, the type): an artist, album, genre or year as its db: URL, a playlist and a track by their URL.
 */
public final class LibraryFavorite {

    private static final String UNRESERVED = "-_.!~*'()";

    private LibraryFavorite() {
    }

    /**
     * What a preset or favorite of an entry keeps; empty for what has no URL (a music folder, "All Songs", a search,
     * …). The kind is playlist for the entries of a list, audio for a track. An entry with a URL keeps its picture (a
     * station's logo); the cover of the library is not kept, it can change with a rescan.
     */
    public static Optional<Playable> of(MenuItem item, MenuTexts menuTexts) {
        return switch (item) {
            case LibraryEntry e -> {
                String name = menuTexts.render(e.title(), TextForm.FULL);
                String url = url(e.object(), name);
                yield url != null && !name.isEmpty()
                        ? Optional.of(new Playable(url, name, UrlKind.PLAYLIST, Optional.empty(), Optional.empty()))
                        : Optional.empty();
            }
            // Perl: XMLBrowser — favorites_url || play || url, type 'audio' with play (a favorite of the library)
            case BrowseNode.UrlEntry u -> {
                String name = menuTexts.render(u.title(), TextForm.FULL);
                if (name.isEmpty()) yield Optional.empty();
                yield Optional.of(u.opens() != null
                        ? Playable.audio(u.url() + "&libraryTracks.library=-1", name)
                        : new Playable(u.url(), name, u.kind(), Optional.empty(),
                                Optional.ofNullable(u.image()).filter(i -> !(i instanceof Image.Cover)).map(Image::path)));
            }
            case TrackEntry t -> {
                String name = menuTexts.render(t.title(), TextForm.FULL);
                yield t.url() != null && !name.isEmpty() ? Optional.of(Playable.audio(t.url(), name))
                        : Optional.empty();
            }
            default -> Optional.empty();
        };
    }

    /**
     * Perl: favorites_url of _artists, _genres, _years, _albums ('db:contributor.name=' . uri_escape_utf8($name), …),
     * the url of a playlist; null: none
     *
     * @param name the name the entry shows
     */
    public static String url(LibraryObject object, String name) {
        return switch (object) {
            case LibraryObject.Artist a -> "db:contributor.name=" + escape(name);
            case LibraryObject.Genre g -> "db:genre.name=" + escape(name);
            // Perl: 'db:year.id=' . ($_->{'name'} || 0)
            case LibraryObject.Year y -> "db:year.id=" + (name == null || name.isEmpty() ? "0" : name);
            case LibraryObject.Album a -> "db:album.title=" + escape(name);
            case LibraryObject.Playlist p -> p.url();
            default -> null;
        };
    }

    /** URI::Escape uri_escape_utf8: every UTF-8 byte that is not unreserved (RFC 2396) as %XX */
    private static String escape(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if (c < 0x80 && (Character.isLetterOrDigit(c) || UNRESERVED.indexOf(c) >= 0)) sb.append((char) c);
            else sb.append('%').append(String.format("%02X", c));
        }
        return sb.toString();
    }
}
