package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Perl: Slim::Utils::ArtworkCache / DbCache — table "cache (k INTEGER PRIMARY KEY, v BLOB)".
 *
 * The cache key k is derived from an MD5 hash of the lookup string
 * (Perl: hex(substr(md5,0,8)) . hex(substr(md5,8,7)) — a 60-bit integer).
 */
@Entity
@Table(name = "artwork_cache")
@Getter
@Setter
@NoArgsConstructor
public class ArtworkCache {

    /** Perl: k — MD5-derived 60-bit integer key. */
    @Id
    @Column(name = "k")
    private Long key;

    /** MIME type of the cached image (e.g. "image/jpeg"). */
    @Column(name = "content_type", length = 32, nullable = false)
    private String contentType;

    /** File modification time (epoch seconds) at time of caching. */
    @Column(name = "mtime")
    private Long mtime;

    /** Original source file path. */
    @Column(name = "original_path", length = 2048)
    private String originalPath;

    /** Perl: v — the cached (possibly resized) image bytes. */
    @Column(name = "data", nullable = false, columnDefinition = "VARBINARY(16777216)")
    private byte[] data;

    public ArtworkCache(Long key, String contentType, Long mtime, String originalPath, byte[] data) {
        this.key = key;
        this.contentType = contentType;
        this.mtime = mtime;
        this.originalPath = originalPath;
        this.data = data;
    }
}
