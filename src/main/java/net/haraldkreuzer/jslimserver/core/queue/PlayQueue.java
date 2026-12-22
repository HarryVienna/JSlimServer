package net.haraldkreuzer.jslimserver.core.queue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The play queue of a player. Perl: Slim::Player::Playlist — $client->playlist (the entries)
 * and $client->shufflelist (their order). All positions are positions in playing order: {@code item(i)} is
 * {@code items[shufflelist[i]]}.
 * <p>
 * The songs of the playback refer to these positions; the queue tells its {@link PlayQueueContext} when they change.
 * Not thread-safe: the queue belongs to a player and runs in its mailbox.
 */
public final class PlayQueue {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayQueue.class);

    private final PlayQueueContext context;

    /** Perl: $client->playlist */
    private final List<QueueItem> items = new ArrayList<>();
    /** Perl: $client->shufflelist — positions in items, in playing order */
    private final List<Integer> shufflelist = new ArrayList<>();

    public PlayQueue(PlayQueueContext context) {
        this.context = context;
    }

    // =================================================================================================================
    // Reading
    // =================================================================================================================

    /** Perl: count */
    public int count() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    /**
     * Perl: track($client, $index) — the entry at a position of the playing order, null outside. Entries added
     * without insert are not in the order until the caller reshuffles (Perl addTracks); until then the position is
     * the position in the order they were added.
     */
    public QueueItem item(int index) {
        if (index < 0) return null;
        if (index >= shufflelist.size()) return itemUnshuffled(index);
        int pos = shufflelist.get(index);
        return pos >= 0 && pos < items.size() ? items.get(pos) : null;
    }

    /** Perl: track($client, $index, undef, 0) — the entry at a position of the order it was added in */
    public QueueItem itemUnshuffled(int index) {
        return index >= 0 && index < items.size() ? items.get(index) : null;
    }

    /** Perl: playList — the entries in the order they were added */
    public List<QueueItem> items() {
        return Collections.unmodifiableList(items);
    }

    /** Perl: shuffleList — positions in {@link #items()}, in playing order */
    public List<Integer> shuffleList() {
        return Collections.unmodifiableList(shufflelist);
    }

    // =================================================================================================================
    // Changing
    // =================================================================================================================

    /**
     * Perl: addTracks($client, $tracksRef, $insert) — appends the entries (inserted after the streaming song with
     * insert), honouring maxPlaylistLength. Returns the number of entries added.
     */
    public int add(List<? extends QueueItem> newItems, boolean insert) {
        OptionalInt maxLength = context.maxLength();

        // How many tracks might we need to remove to make space?
        int need = maxLength.isPresent() ? (items.size() + newItems.size()) - maxLength.getAsInt() : 0;

        if (need > 0) {
            // 1. If we have already-played stuff at the start of the playlist that we can remove, then remove that first
            int canRemove = Math.min(context.playingIndex(), need);
            if (canRemove > 0) {
                LOGGER.info("Removing {} tracks from start of playlist", canRemove);
                need -= remove(0, canRemove);
            }
        }

        if (need > 0 && insert) {
            // 2. If inserting, then try to remove stuff from the end of the playlist
            int canRemove = Math.min((items.size() - 1) - context.streamingIndex(), need);
            if (canRemove > 0) {
                LOGGER.info("Removing {} tracks from end of playlist", canRemove);
                need -= remove(items.size() - canRemove, canRemove);
            }
        }

        int canAdd;
        if (need >= newItems.size()) {
            canAdd = 0;                               // no space to add any tracks
        } else if (need > 0) {
            canAdd = newItems.size() - need;          // can add some tracks
            items.addAll(newItems.subList(0, canAdd));
        } else {
            canAdd = newItems.size();                 // can simply add all tracks
            items.addAll(newItems);
        }

        if (need > 0) context.playlistFull(canAdd, newItems.size());

        if (insert) insertDone(canAdd);
        if (canAdd > 0) context.changed();

        return canAdd;
    }

    /** Perl: _insert_done — moves the appended entries behind the streaming song */
    private void insertDone(int size) {
        int playlistIndex = context.streamingIndex() + 1;
        int moveFrom = count() - size;

        if (context.shuffleMode() != 0) {
            List<Integer> added = new ArrayList<>();
            for (int i = moveFrom; i < moveFrom + size; i++) added.add(i);
            if (count() != size) {
                shufflelist.addAll(Math.min(playlistIndex, shufflelist.size()), added);
            } else {
                shufflelist.addAll(added);
            }
        } else {
            if (count() != size) move(moveFrom, playlistIndex, size);
            reshuffle(false);
        }

        context.refresh(null);
    }

    /**
     * Perl: removeTrack($client, $tracknum, $nTracks) — removes nTracks positions starting at tracknum; stops and
     * jumps on if the playing song is among them. Returns the number of removed entries.
     */
    public int remove(int tracknum, int nTracks) {
        if (nTracks <= 0) nTracks = 1;

        if (tracknum > count() - 1) {
            LOGGER.warn("Attempting to remove track(s) {} beyond end of playlist", tracknum);
            return 0;
        }
        if (tracknum + nTracks > count()) {
            LOGGER.warn("Attempting to remove too many tracks ({})", nTracks);
            nTracks = count() - tracknum;
        }

        boolean stopped = false;
        boolean wasPlaying = context.isPlaying();

        // Stop playing track, if necessary, before cutting old track(s) out of playlist
        int playingSongIndex = context.playingIndex();
        if (playingSongIndex >= tracknum && playingSongIndex < tracknum + nTracks) {
            LOGGER.info("Removing currently playing track.");
            context.stop();
            stopped = true;
        }

        // Remove old tracks from playlist
        if (context.shuffleMode() != 0) {
            // We make a copy of the set of playlist-index values to remove here,
            // so that they are stable while the inner loop may change the values in place.
            List<Integer> playlistIndexes = new ArrayList<>(shufflelist.subList(tracknum, tracknum + nTracks));

            for (int i = 0; i < playlistIndexes.size(); i++) {
                int playlistindex = playlistIndexes.get(i);
                items.remove(playlistindex);
                shufflelist.replaceAll(pos -> pos > playlistindex ? pos - 1 : pos);
                // Perl: the values of the copy are modified in place as well (same scalars)
                playlistIndexes.replaceAll(pos -> pos > playlistindex ? pos - 1 : pos);
            }
            shufflelist.subList(tracknum, tracknum + nTracks).clear();
        } else {
            items.subList(tracknum, tracknum + nTracks).clear();
            resetShufflelist();
        }

        if (!stopped) {
            int first = tracknum;
            int n = nTracks;
            context.renumber(index -> index < first ? index : Math.max(first, index - n));
        } else {
            int songcount = items.size();
            if (playingSongIndex >= songcount) playingSongIndex = songcount - 1;
            if (songcount > 0) context.jump(playingSongIndex, !wasPlaying);
        }

        context.refreshKeepingView();
        context.changed();

        return nTracks;
    }

    /** Perl: removeMultipleTracks($client, $tracks) — removes all entries with these URLs */
    public void removeAll(Collection<String> urls) {
        Set<String> trackEntries = new HashSet<>(urls);

        boolean stopped = false;
        boolean wasPlaying = context.isPlaying();

        int playingTrackPos = position(context.playingIndex());

        // going to need to renumber the entries in the shuffled list
        // will need to map the old position numbers to where the track ends up after all the deletes occur
        Map<Integer, Integer> oldToNew = new HashMap<>();
        int i = 0;
        int oldCount = 0;

        while (i < items.size()) {
            if (trackEntries.contains(items.get(i).url())) {
                items.remove(i);

                if (playingTrackPos == oldCount) {
                    context.stop();
                    stopped = true;
                }
            } else {
                oldToNew.put(oldCount, i);
                i++;
            }
            oldCount++;
        }

        List<Integer> reshuffled = new ArrayList<>();
        Integer newTrack = null;
        boolean getNext = false;
        Map<Integer, Integer> oldToNewShuffled = new HashMap<>();

        // renumber all of the entries in the shuffle list with their new positions, also get an update for the
        // current track, if the currently playing track was deleted, try to play the next track in the new list
        for (int j = 0; j < shufflelist.size(); j++) {
            int oldNum = shufflelist.get(j);

            if (oldNum == playingTrackPos) getNext = true;

            if (oldToNew.containsKey(oldNum)) {
                reshuffled.add(oldToNew.get(oldNum));
                oldToNewShuffled.put(j, reshuffled.size() - 1);
                if (getNext) {
                    newTrack = reshuffled.size() - 1;
                    getNext = false;
                }
            }
        }

        // if we never found a next, we deleted everything after the current track, wrap back to the beginning
        if (getNext) newTrack = 0;

        shufflelist.clear();
        shufflelist.addAll(reshuffled);

        if (stopped && wasPlaying) {
            if (!items.isEmpty()) context.jump(newTrack != null ? newTrack : 0, false);
        } else {
            context.renumber(index -> oldToNewShuffled.getOrDefault(index, 0));
        }

        context.refresh(null);
        context.changed();
    }

    /** Perl: moveSong($client, $src, $dest, $size) */
    public void move(int src, int dest, int size) {
        if (size <= 0) size = 1;
        if (src >= count() || dest >= count() || src < 0 || dest < 0) return;

        List<?> list = context.shuffleMode() != 0 ? shufflelist : items;
        int n = list.size();
        int moved = Math.min(src + size, n) - src;
        int insertAt = Math.min(dest, n - moved);
        moveRange(list, src, dest, size);

        context.renumber(index -> {
            if (index >= src && index < src + moved) return insertAt + (index - src);
            int without = index < src ? index : index - moved;
            return without < insertAt ? without : without + moved;
        });

        context.refresh(null);
        context.changed();
    }

    private static <T> void moveRange(List<T> list, int src, int dest, int size) {
        int end = Math.min(src + size, list.size());
        List<T> moved = new ArrayList<>(list.subList(src, end));
        list.subList(src, end).clear();
        list.addAll(Math.min(dest, list.size()), moved);
    }

    /** The entries of Perl's stopAndClear — the caller stops the playback first */
    public void clear() {
        items.clear();
        reshuffle(false);
    }

    /**
     * The entries and their playing order as they were (from {@link #items()} and {@link #shuffleList()} of this
     * queue before) — the caller cleared the queue
     */
    public void restore(List<? extends QueueItem> entries, List<Integer> order) {
        items.clear();
        items.addAll(entries);
        shufflelist.clear();
        shufflelist.addAll(order);
        context.changed();
    }

    // =================================================================================================================
    // Shuffle — Perl: reshuffle
    // =================================================================================================================

    /**
     * Perl: reshuffle($client, $dontpreservecurrsong) — every time the playlist is modified, the shufflelist should
     * be updated.
     */
    public void reshuffle(boolean dontpreservecurrsong) {
        int songcount = count();

        if (songcount == 0) {
            shufflelist.clear();
            context.refresh(null);
            context.changed();
            return;
        }

        if (songcount <= 1) {
            // Perl: return if $songcount <= 1 — the shufflelist keeps its entry (0)
            if (shufflelist.isEmpty()) shufflelist.add(0);
            context.changed();
            return;
        }

        Integer realsongObj = positionOrNull(context.playingIndex());
        int realsong;
        if (realsongObj == null || dontpreservecurrsong) {
            realsong = -1;
        } else {
            realsong = Math.min(realsongObj, songcount);
        }

        LOGGER.info("Reshuffling, current song index: {}, preserve song? {}", realsong, dontpreservecurrsong ? "no" : "yes");

        // Perl: @realqueue — where the songs of the playback queue are in items, to find them again afterwards
        List<Integer> oldShufflelist = new ArrayList<>(shufflelist);

        resetShufflelist();

        int shuffle = context.shuffleMode();

        if (shuffle == 1) {
            // 1 is shuffle by song
            if (context.balancedShuffle()) {
                LOGGER.debug("Using balanced shuffle");
                Map<Integer, Object> groups = new LinkedHashMap<>();
                for (int pos : shufflelist) groups.put(pos, context.artistOf(items.get(pos)));
                List<Integer> newList = Shuffles.balanced(groups, ThreadLocalRandom.current());
                for (int i = 0; i < songcount; i++) shufflelist.set(i, newList.get(i));
            } else {
                Shuffles.fisherYates(shufflelist, ThreadLocalRandom.current());
            }

            // If we're preserving the current song this places it at the top of the playlist
            if (realsong > -1) {
                int at = shufflelist.indexOf(realsong);
                if (at >= 0) Collections.swap(shufflelist, at, 0);
            }

        } else if (shuffle == 2) {
            // 2 is shuffle by album; the entries without one (remote ones) follow the albums in their order. Unlike
            // Perl: there they are together one more album among the others, but a live stream never ends, and the
            // albums behind it would not play.
            Map<Long, List<Integer>> albumTracks = new LinkedHashMap<>();
            List<Integer> withoutAlbum = new ArrayList<>();
            for (int pos : shufflelist) {
                Long album = context.albumOf(items.get(pos));
                if (album != null) albumTracks.computeIfAbsent(album, k -> new ArrayList<>()).add(pos);
                else withoutAlbum.add(pos);
            }

            // TODO Perl: without a current song, $prefs->client($client)->get('currentSong') is not ported

            Long currentAlbum = realsong > -1 && realsong < items.size() ? context.albumOf(items.get(realsong)) : null;

            List<Long> albums = new ArrayList<>(albumTracks.keySet());
            Shuffles.fisherYates(albums, ThreadLocalRandom.current());

            // Put the album for the currently playing track at the beginning of the list (remove(Object), a Long).
            if (realsong != -1 && currentAlbum != null && albums.remove(currentAlbum)) albums.addFirst(currentAlbum);

            shufflelist.clear();
            // a playing entry without album is the first, like the album of a playing track
            if (withoutAlbum.remove((Integer) realsong)) shufflelist.add(realsong);
            for (Long album : albums) shufflelist.addAll(albumTracks.get(album));
            shufflelist.addAll(withoutAlbum);
        }

        // the songs of the playback queue (and the Java pointers) move to the new position of their entry
        Map<Integer, Integer> newPositionOfItem = new HashMap<>();
        for (int pos = 0; pos < shufflelist.size(); pos++) newPositionOfItem.put(shufflelist.get(pos), pos);
        context.renumber(index -> {
            Integer real = index >= 0 && index < oldShufflelist.size() ? oldShufflelist.get(index) : null;
            Integer moved = real != null ? newPositionOfItem.get(real) : null;
            int newIndex = moved != null ? moved : index;
            return newIndex >= songcount ? 0 : newIndex;
        });

        context.refresh(null);
        context.changed();
    }

    /** Perl: @$shufflelist = (0 .. $#{$playlist}) */
    private void resetShufflelist() {
        shufflelist.clear();
        for (int i = 0; i < items.size(); i++) shufflelist.add(i);
    }

    /** The position in items of a position in playing order, -1 outside */
    private int position(int index) {
        Integer pos = positionOrNull(index);
        return pos != null ? pos : -1;
    }

    private Integer positionOrNull(int index) {
        return index >= 0 && index < shufflelist.size() ? shufflelist.get(index) : null;
    }
}
