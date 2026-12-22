package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.ArtworkCache;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ArtworkCacheRepository extends JpaRepository<ArtworkCache, Long> {

    @Query("SELECT COUNT(a) FROM ArtworkCache a WHERE a.originalPath LIKE 'http%'")
    long countProxied();

    @Query("SELECT a.key FROM ArtworkCache a WHERE a.originalPath LIKE 'http%' ORDER BY COALESCE(a.mtime, 0) ASC")
    List<Long> oldestProxiedKeys(Pageable pageable);
}
