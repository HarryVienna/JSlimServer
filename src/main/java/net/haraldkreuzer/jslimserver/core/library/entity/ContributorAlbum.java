package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Join table: contributor_album. Maps contributors to albums with a specific role.
 * Mirrors the contributor_album table in the original LMS Perl schema.
 */
@Entity
@Table(
    name = "contributor_album",
    uniqueConstraints = @UniqueConstraint(columnNames = {"role", "contributor", "album"}),
    indexes = {
        @Index(name = "contributor_albumContribIndex", columnList = "contributor"),
        @Index(name = "contributor_albumAlbumIndex",   columnList = "album"),
        @Index(name = "contributor_albumRoleIndex",    columnList = "role"),
    }
)
@Getter
@Setter
@NoArgsConstructor
public class ContributorAlbum {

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
    @JoinColumn(name = "album", nullable = false)
    private Album album;

    public ContributorRole getContributorRole() {
        return ContributorRole.fromId(this.role);
    }

    public void setContributorRole(ContributorRole contributorRole) {
        this.role = contributorRole.getId();
    }
}
