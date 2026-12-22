package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ContributorRepository extends JpaRepository<Contributor, Long>, ContributorRepositoryCustom {

    Optional<Contributor> findByName(String name);

    /** Perl: Slim::Schema->single('Contributor', {name => …}) — the first of that name (core.library.DbUrls) */
    Optional<Contributor> findFirstByNameOrderByIdAsc(String name);

    /** Perl: Slim::Schema->single('Contributor', {namesearch => …}) (core.library.DbUrls) */
    Optional<Contributor> findFirstByNamesearchOrderByIdAsc(String namesearch);

    List<Contributor> findAllByOrderByNamesortAscNameAsc();
}
