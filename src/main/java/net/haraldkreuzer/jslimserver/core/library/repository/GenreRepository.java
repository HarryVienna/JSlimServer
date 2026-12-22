package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GenreRepository extends JpaRepository<Genre, Long>, GenreRepositoryCustom {

    Optional<Genre> findByName(String name);

    /** Perl: Slim::Schema->single('Genre', {namesearch => …}) (core.library.DbUrls) */
    Optional<Genre> findFirstByNamesearchOrderByIdAsc(String namesearch);

    List<Genre> findAllByOrderByNamesortAscNameAsc();
}
