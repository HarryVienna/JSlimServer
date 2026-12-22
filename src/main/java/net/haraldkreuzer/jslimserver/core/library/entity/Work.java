package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents a musical work (e.g. a symphony). Mirrors the works table in the LMS Perl schema.
 */
@Entity
@Table(name = "works")
@Getter
@Setter
@NoArgsConstructor
public class Work {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "composer")
    private Contributor composer;

    @Column(nullable = false)
    private String title;

    private String titlesort;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String titlesearch;
}
