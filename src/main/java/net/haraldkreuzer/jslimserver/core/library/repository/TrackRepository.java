package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TrackRepository extends JpaRepository<Track, Long>, TrackRepositoryCustom {

    Optional<Track> findByUrl(String url);

    /** Perl: Slim::Schema->single('Playlist', { 'title' => $playlist_name }) */
    Optional<Track> findFirstByTitleOrderByIdAsc(String title);

    /** The fragment tracks of a cue referenced file (url#start-end) */
    List<Track> findByUrlStartingWith(String prefix);

    Optional<Track> findFirstByCoverid(String coverid);

    @Query("SELECT DISTINCT t FROM Track t WHERE t.album.id = :albumId ORDER BY t.tracknum ASC, t.title ASC")
    List<Track> findByAlbumIdSorted(@Param("albumId") Long albumId);

    /** Perl: Slim::Schema->totalTime — SELECT SUM(secs) FROM tracks WHERE tracks.audio=1 */
    @Query("SELECT SUM(t.secs) FROM Track t WHERE t.audio = true")
    Double totalTime();
}
