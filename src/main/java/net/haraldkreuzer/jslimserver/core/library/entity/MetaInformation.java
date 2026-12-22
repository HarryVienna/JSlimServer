package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Key/value store for library metadata (e.g. last scan time, library version).
 * Mirrors the metainformation table in the LMS Perl schema.
 * The name is the natural primary key.
 */
@Entity
@Table(name = "metainformation")
@Getter
@Setter
@NoArgsConstructor
public class MetaInformation {

    @Id
    @Column(length = 255)
    private String name;

    @Column(length = 255)
    private String value;
}
