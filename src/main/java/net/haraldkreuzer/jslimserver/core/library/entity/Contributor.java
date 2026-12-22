package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "contributors", indexes = {
    @Index(name = "contributorsNameIndex",        columnList = "name"),
    @Index(name = "contributorsSortIndex",        columnList = "namesort"),
    @Index(name = "contributorsSearchIndex",      columnList = "namesearch"),
    @Index(name = "contributorsCustomSearchIndex",columnList = "customsearch"),
    @Index(name = "portraitidIndex",              columnList = "portraitid"),
})
@Getter
@Setter
@NoArgsConstructor
public class Contributor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    private String namesort;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String namesearch;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String customsearch;

    @Column(name = "musicbrainz_id", length = 40)
    private String musicbrainzId;

    /** 8-character hash identifying the portrait/artist image. */
    @Column(name = "portraitid", length = 8)
    private String portraitid;
}
