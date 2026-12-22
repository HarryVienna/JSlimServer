package net.haraldkreuzer.jslimserver.core.library;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The remote tracks the server knows (Perl: %Cache and %idIndex of Slim::Schema::RemoteTrack): a lookup by URL and by
 * id, limited to the {@value #CAPACITY} last used, like Perl's LRU. Every lookup counts as a use. The metadata a
 * queue needs (title, length, icon) lives in its own {@link net.haraldkreuzer.jslimserver.core.queue.RemoteEntry}, so
 * a queue loses nothing when a URL drops out of here.
 * <p>
 * The ids are negative like in Perl (-int($self)) and unique: they count down from -1 and are never given twice.
 * <p>
 * Deviation: no disk cache {@code rt_<id>} → URL. A URL that has dropped out gets a new id when
 * it is used again, and its old id finds nothing. That needs {@value #CAPACITY} other remote URLs between two uses;
 * the status of a queue uses its entries all the time.
 * <p>
 * The lock guards the two indexes of this shared cache, no player state.
 */
@Component
public class RemoteTracks {

    /** Perl: RemoteTrack CACHE_SIZE */
    static final int CAPACITY = 500;

    private final AtomicLong lastId = new AtomicLong();
    private final Map<Long, RemoteTrack> byId = new HashMap<>();
    private final Map<String, RemoteTrack> byUrl = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RemoteTrack> eldest) {
            if (size() <= CAPACITY) return false;
            byId.remove(eldest.getValue().getId());
            return true;
        }
    };

    /** Perl: Slim::Schema::RemoteTrack->updateOrCreate($url) — the known track of the URL, else a new one */
    public synchronized RemoteTrack updateOrCreate(String url) {
        Objects.requireNonNull(url, "url");
        return byUrl.computeIfAbsent(url, u -> {
            RemoteTrack track = new RemoteTrack(u, lastId.decrementAndGet());
            byId.put(track.getId(), track);
            return track;
        });
    }

    /** Perl: Slim::Schema::RemoteTrack->fetch($url) — null if the URL is not known (any more) */
    public synchronized RemoteTrack fetch(String url) {
        return byUrl.get(url);
    }

    /** Perl: Slim::Schema::RemoteTrack->fetchById($id) — null if the id is not known (any more) */
    public synchronized RemoteTrack fetchById(long id) {
        RemoteTrack track = byId.get(id);
        // a use of the URL, like Perl refreshes both caches
        if (track != null) byUrl.get(track.getUrl());
        return track;
    }
}
