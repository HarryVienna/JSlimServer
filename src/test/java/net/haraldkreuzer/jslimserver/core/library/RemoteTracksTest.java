package net.haraldkreuzer.jslimserver.core.library;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** The remote tracks the server knows: unique negative ids, a lookup limited like Perl's LRU, safe in parallel. */
class RemoteTracksTest {

    /** Fills the lookup with this many other stations, the oldest first */
    private static void fill(RemoteTracks tracks, int count) {
        for (int i = 0; i < count; i++) tracks.updateOrCreate("http://radio/other/" + i);
    }

    @Test
    void idsAreNegativeAndNeverGivenTwice() {
        RemoteTracks tracks = new RemoteTracks();
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            long id = tracks.updateOrCreate("http://radio/" + i).getId();
            assertTrue(id < 0, "negative like Perl: " + id);
            assertTrue(ids.add(id), "id given twice: " + id);
        }
    }

    @Test
    void theSameUrlIsTheSameTrack() {
        RemoteTracks tracks = new RemoteTracks();
        RemoteTrack track = tracks.updateOrCreate("http://radio/a");
        track.setTitle("Station A");

        assertSame(track, tracks.updateOrCreate("http://radio/a"));
        assertSame(track, tracks.fetch("http://radio/a"));
        assertSame(track, tracks.fetchById(track.getId()));
        assertNull(tracks.fetch("http://radio/unknown"));
        assertNull(tracks.fetchById(-12345));
    }

    @Test
    void theLeastRecentlyUsedDropsOutOfBothIndexes() {
        RemoteTracks tracks = new RemoteTracks();
        RemoteTrack a = tracks.updateOrCreate("http://radio/a");
        tracks.updateOrCreate("http://radio/b");
        fill(tracks, RemoteTracks.CAPACITY - 2);   // full

        tracks.updateOrCreate("http://radio/d");

        assertNull(tracks.fetch("http://radio/a"));
        assertNull(tracks.fetchById(a.getId()));
        assertNotNull(tracks.fetch("http://radio/b"));
        // used again it is a new track with a new id (no disk cache, see RemoteTracks)
        assertNotEquals(a.getId(), tracks.updateOrCreate("http://radio/a").getId());
    }

    @Test
    void aLookupByUrlCountsAsAUse() {
        RemoteTracks tracks = new RemoteTracks();
        RemoteTrack a = tracks.updateOrCreate("http://radio/a");
        fill(tracks, RemoteTracks.CAPACITY - 1);   // full, a the oldest

        tracks.fetch("http://radio/a");
        tracks.updateOrCreate("http://radio/new");

        assertSame(a, tracks.fetch("http://radio/a"));
        assertNull(tracks.fetch("http://radio/other/0"));
    }

    @Test
    void aLookupByIdCountsAsAUse() {
        // track_id: of a remote track
        RemoteTracks tracks = new RemoteTracks();
        RemoteTrack a = tracks.updateOrCreate("http://radio/a");
        fill(tracks, RemoteTracks.CAPACITY - 1);

        tracks.fetchById(a.getId());
        tracks.updateOrCreate("http://radio/new");

        assertSame(a, tracks.fetchById(a.getId()));
        assertNull(tracks.fetch("http://radio/other/0"));
    }

    @Test
    void parallelCallsForOneUrlMakeOneTrack() throws Exception {
        RemoteTracks tracks = new RemoteTracks();
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<RemoteTrack>> results = IntStream.range(0, threads)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        return tracks.updateOrCreate("http://radio/same");
                    }))
                    .toList();
            start.countDown();
            RemoteTrack first = results.getFirst().get();
            for (Future<RemoteTrack> result : results) assertSame(first, result.get());
            assertSame(first, tracks.fetchById(first.getId()));
            // no orphan under another id: the next new URL gets the next id
            assertEquals(first.getId() - 1, tracks.updateOrCreate("http://radio/other").getId());
        }
    }
}
