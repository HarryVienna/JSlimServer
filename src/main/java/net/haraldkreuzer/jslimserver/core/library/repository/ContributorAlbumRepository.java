package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorAlbum;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ContributorAlbumRepository extends JpaRepository<ContributorAlbum, Long> {

    List<ContributorAlbum> findByAlbumOrderById(Album album);
}
