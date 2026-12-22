package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;

import java.util.List;

/**
 * A part of the library that a list of My Music shows: a track, an artist (in some roles), genres, an album, a saved
 * playlist, a year, a music folder, a virtual library (Perl: the searchTags of Slim::Menu::BrowseLibrary, our
 * &#64;topLevelArgs). null fields are no condition.
 *
 * @param roles         the roles of the artists (Perl: role_id), null: the default roles
 * @param libraryId     the virtual library (not ported: kept as the client gave it)
 * @param onlineArtists the artists without albums in the library are listed too (Perl: the searchTag
 *                      include_online_only_artists of "All Albums"); no condition, but a filter that is not empty
 */
public record LibraryFilter(Long trackId, Long artistId, List<Long> genreIds, Long albumId, Long playlistId,
                            Integer year, Long folderId, List<ContributorRole> roles, String libraryId,
                            boolean onlineArtists) {

    public static final LibraryFilter NONE = new LibraryFilter(null, null, null, null, null, null, null, null, null,
            false);

    public LibraryFilter {
        genreIds = genreIds != null && !genreIds.isEmpty() ? List.copyOf(genreIds) : null;
        roles = roles != null && !roles.isEmpty() ? List.copyOf(roles) : null;
        if (libraryId != null && libraryId.isEmpty()) libraryId = null;
    }

    public LibraryFilter withTrack(Long id) {
        return new LibraryFilter(id, artistId, genreIds, albumId, playlistId, year, folderId, roles, libraryId,
                onlineArtists);
    }

    /** the virtual library as a client names it ("-1": the whole library) */
    public LibraryFilter withLibrary(String id) {
        return new LibraryFilter(trackId, artistId, genreIds, albumId, playlistId, year, folderId, roles, id,
                onlineArtists);
    }

    public LibraryFilter withArtist(Long id) {
        return new LibraryFilter(trackId, id, genreIds, albumId, playlistId, year, folderId, roles, libraryId,
                onlineArtists);
    }

    public LibraryFilter withGenres(List<Long> ids) {
        return new LibraryFilter(trackId, artistId, ids, albumId, playlistId, year, folderId, roles, libraryId,
                onlineArtists);
    }

    public LibraryFilter withAlbum(Long id) {
        return new LibraryFilter(trackId, artistId, genreIds, id, playlistId, year, folderId, roles, libraryId,
                onlineArtists);
    }

    public LibraryFilter withPlaylist(Long id) {
        return new LibraryFilter(trackId, artistId, genreIds, albumId, id, year, folderId, roles, libraryId,
                onlineArtists);
    }

    public LibraryFilter withYear(Integer y) {
        return new LibraryFilter(trackId, artistId, genreIds, albumId, playlistId, y, folderId, roles, libraryId,
                onlineArtists);
    }

    public LibraryFilter withFolder(Long id) {
        return new LibraryFilter(trackId, artistId, genreIds, albumId, playlistId, year, id, roles, libraryId,
                onlineArtists);
    }

    public LibraryFilter withRoles(List<ContributorRole> r) {
        return new LibraryFilter(trackId, artistId, genreIds, albumId, playlistId, year, folderId, r, libraryId,
                onlineArtists);
    }

    public LibraryFilter withOnlineArtists(boolean online) {
        return new LibraryFilter(trackId, artistId, genreIds, albumId, playlistId, year, folderId, roles, libraryId,
                online);
    }

    /** No condition at all */
    public boolean isEmpty() {
        return equals(NONE);
    }

    /** A condition besides the roles and the virtual library (Perl: a searchTag other than role_id, library_id) */
    public boolean narrowed() {
        return trackId != null || artistId != null || genreIds != null || albumId != null || playlistId != null
                || year != null || folderId != null;
    }
}
