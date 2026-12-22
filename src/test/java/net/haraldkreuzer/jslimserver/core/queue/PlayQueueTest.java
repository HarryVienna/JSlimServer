package net.haraldkreuzer.jslimserver.core.queue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The Slim::Player::Playlist logic of the core's play queue, against a fake player. */
class PlayQueueTest {

    /** A player with a song queue of positions (playing = last, streaming = first, like the engine). */
    static final class FakeContext implements PlayQueueContext {
        int shuffle;
        int maxLength;
        boolean balanced;
        boolean playing;
        final LinkedList<Integer> songs = new LinkedList<>();
        final List<String> calls = new ArrayList<>();
        final Map<QueueItem, Long> albums = new HashMap<>();
        int changes;

        @Override public int shuffleMode() { return shuffle; }
        @Override public OptionalInt maxLength() { return maxLength == 0 ? OptionalInt.empty() : OptionalInt.of(maxLength); }
        @Override public boolean balancedShuffle() { return balanced; }
        @Override public String artistOf(QueueItem item) { return ""; }
        @Override public Long albumOf(QueueItem item) { return item.isRemote() ? null : albums.getOrDefault(item, 0L); }
        @Override public int playingIndex() { return songs.isEmpty() ? 0 : songs.getLast(); }
        @Override public int streamingIndex() { return songs.isEmpty() ? 0 : songs.getFirst(); }
        @Override public boolean isPlaying() { return playing; }
        @Override public void stop() { calls.add("stop"); playing = false; }
        @Override public void renumber(IntUnaryOperator f) { songs.replaceAll(f::applyAsInt); }
        @Override public void jump(int index, boolean noplay) { calls.add("jump " + index + (noplay ? " noplay" : "")); }
        @Override public void refresh(Integer index) { }
        @Override public void refreshKeepingView() { }
        @Override public void changed() { changes++; }
        @Override public void playlistFull(int added, int requested) { calls.add("full " + added + "/" + requested); }
    }

    private FakeContext context;
    private PlayQueue queue;

    @BeforeEach
    void setUp() {
        context = new FakeContext();
        queue = new PlayQueue(context);
    }

    private static LibraryTrack t(int n) {
        return new LibraryTrack(n, "file:///music/" + n + ".flac");
    }

    private void add(int... ns) {
        List<QueueItem> items = new ArrayList<>();
        for (int n : ns) items.add(t(n));
        queue.add(items, false);
        queue.reshuffle(false);   // like the commands after addTracks
    }

    private List<Long> order() {
        return IntStream.range(0, queue.shuffleList().size()).mapToObj(i -> ((LibraryTrack) queue.item(i)).trackId()).toList();
    }

    @Test
    void addAppendsInPlayingOrder() {
        add(1, 2, 3);
        assertThat(order()).containsExactly(1L, 2L, 3L);
        assertThat(queue.shuffleList()).containsExactly(0, 1, 2);
    }

    @Test
    void remoteEntriesAndLibraryTracksShareTheQueue() {
        add(1);
        queue.add(List.of(RemoteEntry.of("https://liveradio.swr.de/sw282p3/swr3/play.mp3")), false);

        assertThat(queue.item(1)).isInstanceOf(RemoteEntry.class);
        assertThat(queue.item(1).isRemote()).isTrue();
        assertThat(queue.item(1).url()).isEqualTo("https://liveradio.swr.de/sw282p3/swr3/play.mp3");
    }

    @Test
    void insertGoesBehindTheStreamingSong() {
        add(1, 2, 3);
        context.songs.add(0);
        queue.add(List.of(t(9)), true);

        assertThat(order()).containsExactly(1L, 9L, 2L, 3L);
    }

    @Test
    void maxPlaylistLengthDropsPlayedEntriesFirst() {
        context.maxLength = 3;
        add(1, 2, 3);
        context.songs.add(2);   // playing the third
        add(4, 5);

        assertThat(order()).containsExactly(3L, 4L, 5L);
        assertThat(context.songs).containsExactly(0);   // the playing song moved with its entry
    }

    @Test
    void fullPlaylistAddsNothing() {
        context.maxLength = 2;
        add(1, 2);
        add(3);

        assertThat(order()).containsExactly(1L, 2L);
        assertThat(context.calls).contains("full 0/1");
    }

    @Test
    void everyChangeIsReported() {
        queue.add(List.of(t(1), t(2), t(3)), false);
        assertThat(context.changes).isEqualTo(1);

        queue.move(0, 2, 1);
        queue.remove(0, 1);
        queue.removeAll(List.of(t(3).url()));
        queue.clear();
        assertThat(context.changes).isEqualTo(5);
    }

    @Test
    void addingNothingIsNoChange() {
        context.maxLength = 1;
        add(1);
        int before = context.changes;

        queue.add(List.of(t(2)), false);

        assertThat(context.changes).isEqualTo(before);
    }

    @Test
    void removeBeforeThePlayingSongRenumbersIt() {
        add(1, 2, 3, 4);
        context.songs.add(3);
        queue.remove(0, 2);

        assertThat(order()).containsExactly(3L, 4L);
        assertThat(context.songs).containsExactly(1);
    }

    @Test
    void removeTheStreamingSongRenumbersThePlayingOne() {
        add(1, 2, 3, 4);
        context.songs.addAll(List.of(0, 3));   // repeat: the last one plays, the first one is streamed
        queue.remove(0, 1);

        assertThat(order()).containsExactly(2L, 3L, 4L);
        assertThat(context.songs.getLast()).isEqualTo(2);
    }

    @Test
    void removeThePlayingSongStopsAndJumps() {
        add(1, 2, 3);
        context.songs.add(1);
        context.playing = true;
        queue.remove(1, 1);

        assertThat(order()).containsExactly(1L, 3L);
        assertThat(context.calls).containsExactly("stop", "jump 1");
    }

    @Test
    void removeAllByUrl() {
        add(1, 2, 1, 3);
        context.songs.add(3);
        queue.removeAll(List.of(t(1).url()));

        assertThat(order()).containsExactly(2L, 3L);
        assertThat(context.songs).containsExactly(1);
    }

    @Test
    void moveRenumbersTheSongs() {
        add(1, 2, 3, 4);
        context.songs.add(0);
        queue.move(0, 2, 1);

        assertThat(order()).containsExactly(2L, 3L, 1L, 4L);
        assertThat(context.songs).containsExactly(2);
    }

    @Test
    void moveOfABlockRenumbersSongsByBlockSize() {
        add(1, 2, 3, 4, 5, 6);
        context.songs.addAll(List.of(0, 2, 4));
        queue.move(3, 1, 3); // move [4, 5, 6] to index 1 -> [1, 4, 5, 6, 2, 3]

        assertThat(order()).containsExactly(1L, 4L, 5L, 6L, 2L, 3L);
        assertThat(context.songs).containsExactly(0, 5, 2);
    }

    @Test
    void moveOfABlockForwardRenumbersSongsByBlockSize() {
        add(1, 2, 3, 4, 5, 6);
        context.songs.addAll(List.of(1, 2, 4));
        queue.move(1, 3, 2); // move [2, 3] to index 3 -> [1, 4, 5, 2, 3, 6]

        assertThat(order()).containsExactly(1L, 4L, 5L, 2L, 3L, 6L);
        assertThat(context.songs).containsExactly(3, 4, 2);
    }

    @Test
    void shuffleByTrackKeepsThePlayingSongFirst() {
        add(1, 2, 3, 4, 5, 6);
        context.songs.add(3);   // playing track 4
        context.shuffle = 1;
        queue.reshuffle(false);

        assertThat(order()).hasSize(6).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(order().getFirst()).isEqualTo(4L);
        assertThat(context.songs).containsExactly(0);
    }

    @Test
    void balancedShuffleKeepsAllEntries() {
        add(1, 2, 3, 4, 5, 6);
        context.shuffle = 1;
        context.balanced = true;
        queue.reshuffle(true);

        assertThat(order()).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L);
    }

    /** Two stations around the tracks 1 and 2 of one album and 3 and 4 of another; shuffled by album */
    private void addStationsAndAlbums() {
        queue.add(List.of(RemoteEntry.of("http://radio/r1")), false);
        add(1, 2);
        queue.add(List.of(RemoteEntry.of("http://radio/r2")), false);
        add(3, 4);
        context.albums.put(t(1), 10L);
        context.albums.put(t(2), 10L);
        context.albums.put(t(3), 20L);
        context.albums.put(t(4), 20L);
        context.shuffle = 2;
    }

    private List<String> names() {
        return IntStream.range(0, queue.count())
                .mapToObj(i -> queue.item(i).url().replaceAll(".*/|\\.flac", "")).toList();
    }

    @Test
    void shuffleByAlbumKeepsAlbumsTogether_theStationsBehindThem() {
        addStationsAndAlbums();
        for (int i = 0; i < 20; i++) {
            queue.reshuffle(true);
            assertThat(names()).isIn(List.of("1", "2", "3", "4", "r1", "r2"), List.of("3", "4", "1", "2", "r1", "r2"));
        }
    }

    @Test
    void shuffleByAlbumStartsWithWhatPlays_anAlbumOrAStation() {
        addStationsAndAlbums();
        context.songs.add(4);   // track 3
        queue.reshuffle(false);
        assertThat(names()).containsExactly("3", "4", "1", "2", "r1", "r2");
        assertThat(context.songs).containsExactly(0);

        context.songs.set(0, 5);   // the second station
        queue.reshuffle(false);
        assertThat(names().getFirst()).isEqualTo("r2");
        assertThat(names().getLast()).isEqualTo("r1");
        assertThat(context.songs).containsExactly(0);
    }

    @Test
    void clearEmptiesTheQueue() {
        add(1, 2);
        queue.clear();
        assertThat(queue.count()).isZero();
        assertThat(queue.shuffleList()).isEmpty();
    }

    @Test
    void shufflesSpreadEveryEntryOnce() {
        Map<Integer, String> groups = new LinkedHashMap<>();
        for (int i = 0; i < 20; i++) groups.put(i, i % 3 == 0 ? "a" : "b");
        assertThat(Shuffles.balanced(groups, new Random(1))).containsExactlyInAnyOrderElementsOf(groups.keySet());

        List<Integer> list = new ArrayList<>(groups.keySet());
        Shuffles.fisherYates(list, new Random(1));
        assertThat(list).containsExactlyInAnyOrderElementsOf(groups.keySet());
    }
}
