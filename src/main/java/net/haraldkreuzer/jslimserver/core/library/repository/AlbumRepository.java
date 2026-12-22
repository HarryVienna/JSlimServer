package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AlbumRepository extends JpaRepository<Album, Long>, AlbumRepositoryCustom {

    /** Any album with this title, whoever it is by */
    Optional<Album> findFirstByTitle(String title);

    /** Perl: Slim::Schema->single('Album', {titlesearch => …}) — the first of that search title (core.library.DbUrls) */
    Optional<Album> findFirstByTitlesearchOrderByIdAsc(String titlesearch);
}
