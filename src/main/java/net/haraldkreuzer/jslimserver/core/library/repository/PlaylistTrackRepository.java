package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.PlaylistTrack;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PlaylistTrackRepository extends JpaRepository<PlaylistTrack, Long> {

    List<PlaylistTrack> findByPlaylistOrderByPosition(Track playlist);

    /** Perl: Slim::Schema::ResultSet::PlaylistTrack getTracks — me.playlist = ? ORDER BY me.position */
    List<PlaylistTrack> findByPlaylistIdOrderByPositionAscIdAsc(Long playlistId);

    /**
     * The URLs of the cue sheets with a track that matches the pattern (LIKE with the escape character \), e.g. the
     * tracks "file#start-end" of one audio file
     */
    @Query("""
            SELECT DISTINCT pt.playlist.url FROM PlaylistTrack pt
            WHERE pt.track LIKE :pattern ESCAPE '\\' AND pt.playlist.content_type = 'cue'""")
    List<String> findCueSheetUrlsWithTrackLike(@Param("pattern") String pattern);

    @Modifying
    @Transactional
    void deleteByPlaylist(Track playlist);

    /** Perl: $self->playlist_tracks->delete */
    @Modifying
    @Transactional
    @Query("DELETE FROM PlaylistTrack pt WHERE pt.playlist.id = :playlistId")
    void deleteByPlaylistId(@Param("playlistId") Long playlistId);
}
