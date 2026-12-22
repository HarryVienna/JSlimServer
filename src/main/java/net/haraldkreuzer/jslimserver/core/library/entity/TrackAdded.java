package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * When a file came into the library first (Perl: the column added of tracks_persistent). The rest of the library can be
 * read from the files again, this cannot: it stays when the library is emptied, and when a file is gone.
 */
@Entity
@Table(name = "track_added")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class TrackAdded {

    /** The URL of the track */
    @Id
    private String url;

    /** Epoch seconds */
    @Column(name = "added_time", nullable = false)
    private long addedTime;
}
