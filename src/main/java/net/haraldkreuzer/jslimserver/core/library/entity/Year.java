package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents a release year. The year value itself is the primary key.
 * Mirrors the years table in the LMS Perl schema.
 */
@Entity
@Table(name = "years")
@Getter
@Setter
@NoArgsConstructor
public class Year {

    /** The year value is the primary key; no generated value. */
    @Id
    private Integer id;
}
