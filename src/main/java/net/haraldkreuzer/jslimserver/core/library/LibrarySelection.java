package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;

import java.util.List;

/**
 * A choice from the library — what a list shows and plays: one track, an album, an artist, genres, a year,
 * compilations or not, and searches in titles, artist names and album titles (Perl: the search terms of
 * Slim::Control::Commands _playlistXtracksCommand_parseSearchTerms; the searchTags of Slim::Menu::BrowseLibrary).
 * null: no condition.
 *
 * @param trackId      this track only, if the other conditions take it (Perl: track.id, me.id)
 * @param titleSearch  LIKE patterns on the track titles (Perl: me.titlesearch)
 * @param artistSearch LIKE patterns on the artist names (Perl: contributor.namesearch)
 * @param albumSearch  LIKE patterns on the album titles (Perl: album.titlesearch)
 * @param names        LIKE patterns on the names themselves (Perl: genre.name, contributor.name, album.title, me.title)
 * @param order        how the tracks follow each other
 * @param offset       the first track, null: from the start
 * @param limit        at most this many tracks, null: all
 */
public record LibrarySelection(Long trackId, Long albumId, Long artistId, List<ContributorRole> roles,
                               List<Long> genreIds, Integer year, Integer compilation, List<String> titleSearch,
                               List<String> artistSearch, List<String> albumSearch, NamesLike names, Order order,
                               Long offset, Long limit) {

    /** How the tracks of a selection follow each other */
    public enum Order {
        /** by album where the choice spans albums, else by disc and track (Perl: $albumSort, $trackSort) */
        ALBUMS,
        /** the same with the year of the album first (Perl: the sorts artflow, yearartistalbum, yearalbum) */
        YEAR_FIRST,
        /** the order of the tracks themselves, without album (a sort the server does not know) */
        TRACKS
    }

    /**
     * SQL LIKE patterns (% and _) on the names as they are, case-insensitive; null: no condition (Perl:
     * playlistXalbumCommand — { 'genre.name' => { like => … } }, contributor.name, album.title, me.title).
     * Case-insensitive for every letter; SQLite's LIKE in Perl only for ASCII, so
     * "électro" finds the genre "Électro" here, not in the LMS.
     *
     * @param genre  the name of one of the track's genres
     * @param artist the name of one of the track's contributors, in any role
     * @param album  the title of the track's album
     * @param title  the title of the track
     */
    public record NamesLike(String genre, String artist, String album, String title) {

        /** true if no name is a condition */
        public boolean isEmpty() {
            return genre == null && artist == null && album == null && title == null;
        }
    }

    public static final LibrarySelection ALL = new LibrarySelection(null, null, null, null, null, null, null, null,
            null, null, null, Order.ALBUMS, null, null);

    public LibrarySelection {
        roles = roles != null && !roles.isEmpty() ? List.copyOf(roles) : null;
        genreIds = genreIds != null ? List.copyOf(genreIds) : null;
        titleSearch = titleSearch != null ? List.copyOf(titleSearch) : null;
        artistSearch = artistSearch != null ? List.copyOf(artistSearch) : null;
        albumSearch = albumSearch != null ? List.copyOf(albumSearch) : null;
        if (names != null && names.isEmpty()) names = null;
        if (order == null) order = Order.ALBUMS;
    }

    /** A choice without role constraint or conditions on the names */
    public LibrarySelection(Long trackId, Long albumId, Long artistId, List<Long> genreIds, Integer year,
                            Integer compilation, List<String> titleSearch, List<String> artistSearch,
                            List<String> albumSearch, Order order, Long offset, Long limit) {
        this(trackId, albumId, artistId, null, genreIds, year, compilation, titleSearch, artistSearch, albumSearch,
                null, order, offset, limit);
    }

    public LibrarySelection withTrack(Long track) {
        return new LibrarySelection(track, albumId, artistId, roles, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withAlbum(Long album) {
        return new LibrarySelection(trackId, album, artistId, roles, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withArtist(Long artist) {
        return new LibrarySelection(trackId, albumId, artist, roles, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withRoles(List<ContributorRole> r) {
        return new LibrarySelection(trackId, albumId, artistId, r, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withGenres(List<Long> genres) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genres, year, compilation, titleSearch,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withYear(Integer y) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, y, compilation, titleSearch,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withCompilation(Integer c) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, c, titleSearch, artistSearch,
                albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withTitleSearch(List<String> patterns) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, compilation, patterns,
                artistSearch, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withArtistSearch(List<String> patterns) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, compilation, titleSearch,
                patterns, albumSearch, names, order, offset, limit);
    }

    public LibrarySelection withAlbumSearch(List<String> patterns) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, compilation, titleSearch,
                artistSearch, patterns, names, order, offset, limit);
    }

    public LibrarySelection withNames(NamesLike n) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, n, order, offset, limit);
    }

    public LibrarySelection withOrder(Order o) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, names, o, offset, limit);
    }

    public LibrarySelection withRange(Long from, Long count) {
        return new LibrarySelection(trackId, albumId, artistId, roles, genreIds, year, compilation, titleSearch,
                artistSearch, albumSearch, names, order, from, count);
    }
}
