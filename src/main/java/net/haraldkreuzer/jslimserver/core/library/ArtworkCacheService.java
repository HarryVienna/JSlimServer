package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.ArtworkCache;
import net.haraldkreuzer.jslimserver.core.library.repository.ArtworkCacheRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;

/**
 * The rendered images the server keeps (Perl: Slim::Utils::ArtworkCache): the covers of the library in the sizes
 * asked, the images of the image proxy. Keyed by the request ("f043f743/cover_41x41_m.png",
 * "imageproxy/&lt;url&gt;/image.png"). The key of the table is our own (the first 8 bytes of the MD5 of the request),
 * not Perl's DbCache key: nobody outside sees it.
 */
@Service
public class ArtworkCacheService {

    private final ArtworkCacheRepository repository;

    public ArtworkCacheService(ArtworkCacheRepository repository) {
        this.repository = repository;
    }

    /** Perl: $cache->get($key) — empty if not kept */
    @Transactional(readOnly = true)
    public Optional<ArtworkCache> get(String cacheKey) {
        return repository.findById(toDbKey(cacheKey));
    }

    /** Perl: $cache->set($key, ...) */
    @Transactional
    public void set(String cacheKey, String contentType, Long mtime, String originalPath, byte[] data) {
        repository.save(new ArtworkCache(toDbKey(cacheKey), contentType, mtime, originalPath, data));
    }

    /** Perl: ArtworkCache->wipe, part of Slim::Schema wipeAllData — everything, the images of the proxy too */
    @Transactional
    public void wipe() {
        repository.deleteAllInBatch();
    }

    /** Evicts the oldest proxied entries (http/https URLs) when their count exceeds {@code maxEntries} */
    @Transactional
    public void trimProxied(int maxEntries) {
        long excess = repository.countProxied() - maxEntries;
        if (excess > 0) {
            repository.deleteAllByIdInBatch(
                    repository.oldestProxiedKeys(PageRequest.of(0, (int) Math.min(excess, 500))));
        }
    }

    private static long toDbKey(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 is part of every JVM", e);
        }
    }
}
