package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "tracks", indexes = {
    @Index(name = "trackTitleIndex",      columnList = "title"),
    @Index(name = "trackAlbumIndex",      columnList = "album"),
    @Index(name = "ctSortIndex",          columnList = "content_type"),
    @Index(name = "trackSortIndex",       columnList = "titlesort"),
    @Index(name = "trackSearchIndex",     columnList = "titlesearch"),
    @Index(name = "trackCustomSearchIndex",columnList = "customsearch"),
    @Index(name = "trackBitrateIndex",    columnList = "bitrate"),
    @Index(name = "trackDiscIndex",       columnList = "disc"),
    @Index(name = "trackFilesizeIndex",   columnList = "filesize"),
    @Index(name = "trackTimestampIndex",  columnList = "file_timestamp"),
    @Index(name = "trackTracknumIndex",   columnList = "tracknum"),
    @Index(name = "trackAudioIndex",      columnList = "audio"),
    @Index(name = "trackLyricsIndex",     columnList = "lyrics"),
    @Index(name = "trackRemoteIndex",     columnList = "remote"),
    @Index(name = "trackLosslessIndex",   columnList = "lossless"),
    @Index(name = "urlIndex",             columnList = "url"),
    @Index(name = "coveridIndex",         columnList = "coverid"),
    @Index(name = "tracksWorkIndex",      columnList = "work"),
})
@Getter
@Setter
public class Track implements TrackItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Perl: url column — the URL of the track, for a file its file:// URL (FileUrls.fileURLFromPath), as in Perl */
    @Column(nullable = false, unique = true)
    private String url;

    @Column(nullable = false)
    private String title;

    private String titlesort;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String titlesearch;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String customsearch;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "album")
    private Album album;

    /** What the file says about the album; null if nothing */
    @Embedded
    private AlbumTags albumTags;

    private Integer tracknum;

    /** Disc number within a multi-disc release. */
    private Integer disc;

    @Column(name = "release_year")
    private Integer year;

    /** Duration in seconds. */
    private Double secs;

    private Float bitrate;

    /** Perl: tracks.vbr_scale — set (1) for VBR files, see Slim::Formats::* VBR_SCALE */
    @Column(name = "vbr_scale")
    private String vbrScale;

    /** Perl: tracks.tagversion — the tag formats of the file, e.g. "ID3v2.3.0, ID3v1.1" (Slim::Formats::* TAGVERSION) */
    @Column(name = "tagversion")
    private String tagversion;

    /** Perl: tracks.dlna_profile — the DLNA profile of the audio, e.g. "MP3", "LPCM" (Audio::Scan dlna_profile) */
    @Column(name = "dlna_profile", length = 32)
    private String dlnaProfile;

    private Integer samplerate;

    /** Bits per sample (e.g. 16, 24, 32). Perl: $track->samplesize() */
    private Integer samplesize;

    private Integer channels;

    private Long filesize;

    /** File modification timestamp (epoch seconds). */
    @Column(name = "file_timestamp")
    private Long timestamp;

    /** When this track was added to the library (epoch seconds). */
    @Column(name = "added_time")
    private Long addedTime;

    /** When this track was last updated in the library (epoch seconds). */
    @Column(name = "updated_time")
    private Long updatedTime;

    /** Primary/track artist. */
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "primary_artist")
    private Contributor primaryArtist;

    /** Audio format: mp3, flac, ogg, aac, wma, wav, aif, etc. */
    private String content_type;

    /** True for lossless formats (flac, wav, aiff). */
    private Boolean lossless;

    /** True for audio tracks (as opposed to video). */
    private Boolean audio;

    /** True for remote streams. */
    private Boolean remote;

    /** 8-character hash identifying the artwork for this track. */
    private String coverid;

    /**
     * Perl: tracks.cover — the size of the embedded picture (digits), the path of a standalone
     * image file, or an http URL; null without artwork.
     */
    private String cover;

    @Column(name = "replay_gain")
    private Float replayGain;

    @Column(name = "replay_peak")
    private Float replayPeak;

    @Column(name = "musicbrainz_id", length = 40)
    private String musicbrainzId;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String lyrics;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
        name = "genre_track",
        joinColumns = @JoinColumn(name = "track"),
        inverseJoinColumns = @JoinColumn(name = "genre"),
        indexes = {
            @Index(name = "genre_trackGenreIndex", columnList = "genre"),
            @Index(name = "genre_trackTrackIndex", columnList = "track"),
        }
    )
    private List<Genre> genres = new ArrayList<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "work")
    private Work work;

    /**
     * CUE sheet track: start position in the parent audio file (milliseconds).
     * Null for normal (non-CUE) tracks.
     */
    @Column(name = "start_offset")
    private Long startOffset;

    /**
     * CUE sheet track: end position in the parent audio file (milliseconds).
     * Null for normal tracks and for the last track of a CUE sheet (stream to EOF).
     */
    @Column(name = "end_offset")
    private Long endOffset;

    /** True if this is a virtual track created from a CUE sheet. */
    @Column(name = "cue_track")
    private Boolean cueTrack;

    /** An album a track comes to or leaves is outdated: it is made anew from its tracks (scan.AlbumSummary) */
    public void setAlbum(Album album) {
        if (this.album != null) this.album.setOutdated(true);
        if (album != null) album.setOutdated(true);
        this.album = album;
    }

    @Override
    public Long id() {
        return id;
    }

    @Override
    public String url() {
        return url;
    }

    @Override
    public String title() {
        return title;
    }

    /** Perl: $track->path — a playlist: URL as its file, the file path of a file URL, else the URL */
    @Override
    public String path() {
        String fileUrl = url.replaceFirst("^playlist:", "file:");
        return FileUrls.isFileURL(fileUrl) ? FileUrls.pathFromFileURL(fileUrl).toString() : fileUrl;
    }

    @Override
    public String contentType() {
        return content_type;
    }

    @Override
    public Double secs() {
        return secs;
    }

    @Override
    public String coverid() {
        return coverid;
    }

    /**
     * Perl: Slim::Schema::Track duration — sprintf('%s:%02s', int($secs / 60), $secs % 60) if defined $secs;
     * otherwise the sub returns the false value of "defined $secs", the empty string.
     */
    @Override
    public String duration() {
        return secs != null ? String.format("%d:%02d", (long) (secs / 60), (long) (secs % 60)) : "";
    }
}
