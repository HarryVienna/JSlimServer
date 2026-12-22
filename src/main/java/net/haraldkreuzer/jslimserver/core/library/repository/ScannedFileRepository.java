package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.ScannedFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ScannedFileRepository extends JpaRepository<ScannedFile, String> {

    Optional<ScannedFile> findByUrl(String url);
}
