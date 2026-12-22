package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents a track within a playlist file.
 * Mirrors the playlist_track table in the LMS Perl schema.
 */
@Entity
@Table(name = "playlist_track", indexes = {
    @Index(name = "positionIndex", columnList = "position"),
    @Index(name = "playlistIndex", columnList = "playlist"),
})
@Getter
@Setter
@NoArgsConstructor
public class PlaylistTrack {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Position of the track within the playlist (0-based). */
    private Integer position;

    /** The playlist file track (a Track entity whose url points to the playlist file). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "playlist")
    private Track playlist;

    /** URL of the actual audio track referenced by the playlist entry. */
    @Column(nullable = false)
    private String track;
}
