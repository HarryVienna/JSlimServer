package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.Year;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.YearRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a db: URL names in the library (Perl: Slim::Control::Commands _playlistXtracksCommand_parseDbItem) — the URLs
 * that favorites and presets keep for an artist, an album, a genre or a year (core.menu.library.LibraryFavorite):
 * db:contributor.name=…, db:album.title=…, db:genre.name=…, db:year.id=…. Each term class.column=value names one
 * object (Perl: Slim::Schema->single); the terms together are one choice.
 */
@Service
public class DbUrls {

    private static final Logger LOGGER = LoggerFactory.getLogger(DbUrls.class);

    /** Perl: /^db:(\w+\.\w+=.+)$/ */
    private static final Pattern DB_URL = Pattern.compile("^db:(\\w+\\.\\w+=.+)$", Pattern.DOTALL);
    /** Perl: /^(\w+)\.(\w+)=(.*)$/ */
    private static final Pattern TERM = Pattern.compile("^(\\w+)\\.(\\w+)=(.*)$", Pattern.DOTALL);
    /** Perl: /^db:album\.(\w+)=(.+)/ */
    private static final Pattern ALBUM_URL = Pattern.compile("^db:album\\.(\\w+)=(.+)", Pattern.DOTALL);
    /** Perl: OpmlFavorites _prepareDbItems — /^db:(\w+)\.(\w+)=(.+)/, one term */
    private static final Pattern SINGLE_URL = Pattern.compile("^db:(\\w+)\\.(\\w+)=(.+)", Pattern.DOTALL);

    /** The one album, artist or genre of a db: URL with one term (Perl: Slim::Schema->single($class, {$key => $value})) */
    public sealed interface Single {
        record OfAlbum(Album album) implements Single {
        }

        record OfArtist(Contributor artist) implements Single {
        }

        record OfGenre(Genre genre) implements Single {
        }
    }

    /** What a db: URL names */
    public sealed interface DbItem {

        /** The tracks of an album, an artist, a genre or a year, or of several of them together */
        record Tracks(LibrarySelection selection) implements DbItem {
        }

        /**
         * A saved playlist: its entries (Perl: playlist.id without track.id — a container, the other terms do not
         * count)
         */
        record SavedPlaylist(Track playlist) implements DbItem {
        }

        /** One track, if it belongs to the choice of the other terms (Perl: track.id — me.id with the other terms) */
        record Song(Track track, LibrarySelection within) implements DbItem {
        }
    }

    private final AlbumRepository albums;
    private final ContributorRepository contributors;
    private final GenreRepository genres;
    private final YearRepository years;
    private final TrackRepository tracks;

    public DbUrls(AlbumRepository albums, ContributorRepository contributors, GenreRepository genres,
                  YearRepository years, TrackRepository tracks) {
        this.albums = albums;
        this.contributors = contributors;
        this.genres = genres;
        this.years = years;
        this.tracks = tracks;
    }

    /** Perl: $path =~ /^db:/ */
    public static boolean isDbUrl(String url) {
        return url != null && url.startsWith("db:");
    }

    /**
     * What the URL names; empty if it is no db: URL or names nothing in the library. Of each class the last term
     * counts (Perl: $classes{$class} = $obj); a term whose object is not found does not count.
     */
    @Transactional(readOnly = true)
    public Optional<DbItem> resolve(String url) {
        Matcher m = url != null ? DB_URL.matcher(url) : null;
        if (m == null || !m.matches()) return Optional.empty();

        Album album = null;
        Contributor artist = null;
        Genre genre = null;
        Year year = null;
        Track track = null;
        Track playlist = null;

        for (String term : m.group(1).split("&")) {
            // If $terms has a leading &, split will generate an initial empty string
            if (term.isEmpty()) continue;

            Matcher t = TERM.matcher(term);
            if (!t.matches()) continue;

            // Perl: ucfirst($1) is the class of the schema
            String type = t.group(1).substring(0, 1).toLowerCase(Locale.ROOT) +t.group(1).substring(1);
            String column = unescape(t.group(2));
            String value = unescape(t.group(3));

            switch (type) {
                case "album" -> album = album(column, value);
                case "contributor" -> artist = contributor(column, value);
                case "genre" -> genre = genre(column, value);
                case "year" -> year = year(column, value);
                // Bug 4790: a track of content type 'dir' (a folder's URL) does not count — folders are no tracks here
                case "track" -> track = track(column, value);
                case "playlist" -> playlist = track(column, value);
                // Perl: librarytracks.library — the tracks of a library; here always the whole library
                case "libraryTracks" -> { }
                default -> LOGGER.warn("db: URL {}: the class {} is not ported", url, type);
            }
        }

        LibrarySelection choice = LibrarySelection.ALL
                .withAlbum(album != null ? album.getId() : null)
                .withArtist(artist != null ? artist.getId() : null)
                .withGenres(genre != null ? List.of(genre.getId()) : null)
                .withYear(year != null ? year.getId() : null);

        if (track != null) return Optional.of(new DbItem.Song(track, choice));
        if (playlist != null) return Optional.of(new DbItem.SavedPlaylist(playlist));
        if (album != null || artist != null || genre != null || year != null) {
            return Optional.of(new DbItem.Tracks(choice));
        }
        return Optional.empty();
    }

    /**
     * The album of a URL db:album.&lt;column&gt;=&lt;value&gt; (Perl: Slim::Player::ProtocolHandlers iconForURL — one term,
     * the rest of the URL is its value); empty for another URL or an album that is not there
     */
    @Transactional(readOnly = true)
    public Optional<Album> album(String url) {
        Matcher m = url != null ? ALBUM_URL.matcher(url) : null;
        if (m == null || !m.matches()) return Optional.empty();
        return Optional.ofNullable(album(m.group(1), unescape(m.group(2))));
    }

    /**
     * Perl: OpmlFavorites _dbItem — the album, artist or genre of db:album|contributor|genre.&lt;column&gt;=&lt;value&gt;
     * (the rest of the URL is the value); empty for another URL or one that names nothing
     */
    @Transactional(readOnly = true)
    public Optional<Single> single(String url) {
        Matcher m = url != null ? SINGLE_URL.matcher(url) : null;
        if (m == null || !m.matches()) return Optional.empty();
        String column = m.group(2);
        String value = unescape(m.group(3));
        return switch (m.group(1)) {
            case "album" -> Optional.ofNullable(album(column, value)).map(Single.OfAlbum::new);
            case "contributor" -> Optional.ofNullable(contributor(column, value)).map(Single.OfArtist::new);
            case "genre" -> Optional.ofNullable(genre(column, value)).map(Single.OfGenre::new);
            default -> Optional.empty();
        };
    }

    private Album album(String column, String value) {
        return switch (column) {
            case "id" -> id(value).flatMap(albums::findById).orElse(null);
            case "title" -> albums.findFirstByTitle(value).orElse(null);
            case "titlesearch" -> albums.findFirstByTitlesearchOrderByIdAsc(value).orElse(null);
            default -> notPorted("album", column);
        };
    }

    private Contributor contributor(String column, String value) {
        return switch (column) {
            case "id" -> id(value).flatMap(contributors::findById).orElse(null);
            case "name" -> contributors.findFirstByNameOrderByIdAsc(value).orElse(null);
            case "namesearch" -> contributors.findFirstByNamesearchOrderByIdAsc(value).orElse(null);
            default -> notPorted("contributor", column);
        };
    }

    private Genre genre(String column, String value) {
        return switch (column) {
            case "id" -> id(value).flatMap(genres::findById).orElse(null);
            case "name" -> genres.findByName(value).orElse(null);
            case "namesearch" -> genres.findFirstByNamesearchOrderByIdAsc(value).orElse(null);
            default -> notPorted("genre", column);
        };
    }

    private Year year(String column, String value) {
        if (!column.equals("id")) return notPorted("year", column);
        return id(value).flatMap(id -> years.findById(id.intValue())).orElse(null);
    }

    private Track track(String column, String value) {
        return switch (column) {
            case "id" -> id(value).flatMap(tracks::findById).orElse(null);
            case "url" -> tracks.findByUrl(value).orElse(null);
            default -> notPorted("track", column);
        };
    }

    private static <T> T notPorted(String type, String column) {
        // Unlike Perl: Perl looks up any column of the schema; Java only the ones the URLs of the LMS use
        LOGGER.warn("db: URL: the column {}.{} is not ported", type, column);
        return null;
    }

    private static Optional<Long> id(String value) {
        try {
            return Optional.of(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Perl: URI::Escape::uri_unescape, then utf8::decode — %XX to bytes ('+' stays), read as UTF-8; bytes that are no
     * UTF-8 stay as they are (Latin-1)
     */
    static String unescape(String s) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) == '%' && i + 2 < s.length()
                    && Character.digit(s.charAt(i + 1), 16) >= 0 && Character.digit(s.charAt(i + 2), 16) >= 0) {
                bytes.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                i += 3;
            } else {
                int end = i + Character.charCount(s.codePointAt(i));
                bytes.writeBytes(s.substring(i, end).getBytes(StandardCharsets.UTF_8));
                i = end;
            }
        }
        byte[] raw = bytes.toByteArray();
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            LOGGER.warn("The following value is not UTF-8 encoded: {}", s);
            return new String(raw, StandardCharsets.ISO_8859_1);
        }
    }
}
