package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorAlbum;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorTrack;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.AlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorAlbumRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorTrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.GenreRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackComment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Read-only lookup facade over the music library's repositories for other core packages (playback, player, queue,
 * menus, alarm, favorites, random mix), keeping {@code core.library.repository} encapsulated inside {@code core.library}.
 */
@Service
@Transactional(readOnly = true)
public class LibraryCatalog {

    /** A track id with its primary artist id (null if none), for balanced random mixes */
    public record MixTrack(long trackId, Long artistId) {
    }

    private final TrackRepository tracks;
    private final AlbumRepository albums;
    private final ContributorRepository contributors;
    private final GenreRepository genres;
    private final ContributorAlbumRepository contributorAlbums;
    private final ContributorTrackRepository contributorTracks;

    public LibraryCatalog(TrackRepository tracks, AlbumRepository albums, ContributorRepository contributors,
                          GenreRepository genres, ContributorAlbumRepository contributorAlbums,
                          ContributorTrackRepository contributorTracks) {
        this.tracks = tracks;
        this.albums = albums;
        this.contributors = contributors;
        this.genres = genres;
        this.contributorAlbums = contributorAlbums;
        this.contributorTracks = contributorTracks;
    }

    public Optional<Track> track(long id) {
        return tracks.findById(id);
    }

    public Optional<Track> trackByUrl(String url) {
        return tracks.findByUrl(url);
    }

    public List<Track> tracksByIds(Collection<Long> ids) {
        return tracks.findAllById(ids);
    }

    public Optional<Album> album(long id) {
        return albums.findById(id);
    }

    public Optional<Contributor> contributor(long id) {
        return contributors.findById(id);
    }

    public Optional<Genre> genre(long id) {
        return genres.findById(id);
    }

    public List<Genre> allGenresSorted() {
        return genres.findAllByOrderByNamesortAscNameAsc();
    }

    public List<Track> albumTracks(long albumId) {
        return tracks.findByAlbumIdSorted(albumId);
    }

    public List<ContributorAlbum> albumContributors(Album album) {
        return contributorAlbums.findByAlbumOrderById(album);
    }

    public List<ContributorTrack> trackContributors(Track track) {
        return contributorTracks.findByTrack(track);
    }

    public List<Named> trackGenres(long trackId) {
        return tracks.trackGenres(List.of(trackId)).stream()
                .map(g -> new Named(g.id(), g.name()))
                .toList();
    }

    public String trackComment(long trackId) {
        return TrackComment.joined(tracks.trackComments(List.of(trackId)));
    }

    public List<MixTrack> mixTracks(List<Long> genreIds, Integer year) {
        return tracks.mixTracks(genreIds, year).stream()
                .map(t -> new MixTrack(t.trackId(), t.artistId()))
                .toList();
    }

    public List<Integer> mixYears(List<Long> genreIds) {
        return tracks.mixYears(genreIds);
    }
}
