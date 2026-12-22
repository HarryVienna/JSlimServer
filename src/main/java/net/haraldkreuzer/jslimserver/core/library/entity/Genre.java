package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "genres", indexes = {
    @Index(name = "genreNameIndex",        columnList = "name"),
    @Index(name = "genreSortIndex",        columnList = "namesort"),
    @Index(name = "genreSearchIndex",      columnList = "namesearch"),
    @Index(name = "genreCustomSearchIndex",columnList = "customsearch"),
})
@Getter
@Setter
public class Genre {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    private String namesort;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String namesearch;

    @Column(columnDefinition = "VARCHAR_IGNORECASE")
    private String customsearch;

    @ManyToMany(mappedBy = "genres")
    private List<Track> tracks = new ArrayList<>();
}
