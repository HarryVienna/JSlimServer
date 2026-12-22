package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Tracks files that have been scanned, used for change detection.
 * Mirrors the scanned_files table in the LMS Perl schema.
 * The file URL (path) is the natural primary key.
 */
@Entity
@Table(name = "scanned_files", indexes = {
    @Index(name = "scannedUrlIndex", columnList = "url"),
})
@Getter
@Setter
@NoArgsConstructor
public class ScannedFile {

    /** Absolute file path. Acts as the natural primary key. */
    @Id
    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String url;

    /** File modification timestamp (epoch seconds). */
    private Long timestamp;

    private Long filesize;
}
