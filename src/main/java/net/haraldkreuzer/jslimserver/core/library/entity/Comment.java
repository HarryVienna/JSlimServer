package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Stores comment tags for tracks.
 * Mirrors the comments table in the LMS Perl schema.
 */
@Entity
@Table(name = "comments", indexes = {
    @Index(name = "comments_trackIndex", columnList = "track"),
})
@Getter
@Setter
@NoArgsConstructor
public class Comment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "track")
    private Track track;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String value;
}
