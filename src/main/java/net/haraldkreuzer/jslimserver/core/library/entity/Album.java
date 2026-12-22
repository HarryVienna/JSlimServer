package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "albums", indexes = {
    @Index(name = "albumsTitleIndex",       columnList = "title"),
    @Index(name = "albumsSortIndex",        columnList = "titlesort"),
    @Index(name = "albumsSearchIndex",      columnList = "titlesearch"),
    @Index(name = "albumsCustomSearchIndex",columnList = "customsearch"),
    @Index(name = "compilationSortIndex",   columnList = "compilation"),
    @Index(name = "albumsYearIndex",        columnList = "release_year"),
    @Index(name = "albumsDiscIndex",        columnList = "disc"),
    @Index(name = "albumsDiscCountIndex",   columnList = "discc"),
    @Index(name = "albumsArtworkIndex",     columnList = "artwork"),
    @Index(name = "albumsReleaseTypeIndex", columnList = "release_type"),
})
@Getter
@Setter
@NoArgsConstructor
public class Album {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private String titlesort;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String titlesearch;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String customsearch;

    @Column(name = "release_year")
    private Integer year;

    private Boolean compilation;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "contributor")
    private Contributor contributor;

    @OneToMany(mappedBy = "album", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Track> tracks = new ArrayList<>();

    /** Coverid of the track that holds the artwork for this album. */
    private String artwork;

    /** Current disc number (for multi-disc releases). */
    private Integer disc;

    /** Total disc count (for multi-disc releases). */
    private Integer discc;

    @Column(name = "replay_gain")
    private Float replayGain;

    @Column(name = "replay_peak")
    private Float replayPeak;

    @Column(name = "musicbrainz_id", length = 40)
    private String musicbrainzId;

    /** Release type (e.g. "Album", "Single", "EP", "Compilation"). */
    @Column(name = "release_type", length = 64)
    private String releaseType;

    /** Record label. */
    private String label;

    /** Album subtitle. */
    private String subtitle;

    /** One of its tracks came, changed or went since the album was made from its tracks (AlbumSummary) */
    @Column(nullable = false)
    private boolean outdated;
}
