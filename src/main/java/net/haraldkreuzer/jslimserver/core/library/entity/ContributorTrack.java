package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Join table: contributor_track. Maps contributors to tracks with a specific role.
 * Mirrors the contributor_track table in the original LMS Perl schema.
 */
@Entity
@Table(
    name = "contributor_track",
    uniqueConstraints = @UniqueConstraint(columnNames = {"role", "contributor", "track"}),
    indexes = {
        @Index(name = "contributor_trackContribIndex", columnList = "contributor"),
        @Index(name = "contributor_trackTrackIndex",   columnList = "track"),
        @Index(name = "contributor_trackRoleIndex",    columnList = "role"),
    }
)
@Getter
@Setter
@NoArgsConstructor
public class ContributorTrack {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Numeric role id matching ContributorRole. */
    @Column(nullable = false)
    private int role;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "contributor", nullable = false)
    private Contributor contributor;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "track", nullable = false)
    private Track track;

    public ContributorRole getContributorRole() {
        return ContributorRole.fromId(this.role);
    }

    public void setContributorRole(ContributorRole contributorRole) {
        this.role = contributorRole.getId();
    }
}
