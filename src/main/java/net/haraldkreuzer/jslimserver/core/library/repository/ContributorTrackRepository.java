package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorTrack;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface ContributorTrackRepository extends JpaRepository<ContributorTrack, Long> {

    List<ContributorTrack> findByTrack(Track track);

    boolean existsByRoleAndContributorAndTrack(int role, Contributor contributor, Track track);

    @Modifying
    @Transactional
    void deleteByTrack(Track track);
}
