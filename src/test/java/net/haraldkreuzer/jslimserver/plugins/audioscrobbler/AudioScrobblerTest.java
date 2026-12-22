package net.haraldkreuzer.jslimserver.plugins.audioscrobbler;

import net.haraldkreuzer.jslimserver.core.menu.info.StreamInfoMenu;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.GenreList;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.info.TrackInfoMenu;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.AudioScrobblerSettings.Account;
import net.haraldkreuzer.jslimserver.plugins.audioscrobbler.PlayerScrobblerSettings.QueuedTrack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The scrobbler's behaviour (Perl: Slim::Plugin::AudioScrobbler::Plugin) with the player and Last.fm as stand-ins */
class AudioScrobblerTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:2b:05:91");

    @TempDir
    Path prefs;

    private SettingsStore store;
    private final AtomicReference<PlayerScrobblerSettings> playerState =
            new AtomicReference<>(new PlayerScrobblerSettings(Optional.of("harald"), List.of()));
    private final AudioScrobblerClient client = mock(AudioScrobblerClient.class);
    private final GenreList genres = mock(GenreList.class);
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    private final Player player = mock(Player.class);
    private final Song song = mock(Song.class);
    private final Playback playback = mock(Playback.class);
    /** the time of the scrobbler, moved by the test */
    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);
    private final Clock clock = mock(Clock.class);
    private final Track track = mock(Track.class);
    /** the track of the playing song */
    private final AtomicReference<Track> playing = new AtomicReference<>(track);
    private final List<List<QueuedTrack>> submitted = Collections.synchronizedList(new ArrayList<>());
    private PlayerSettingsService playerSettings;
    private Players players;
    private AudioScrobbler scrobbler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
        store.update(AudioScrobblerSettings.AREA, s -> s.withAccounts(List.of(
                new Account("harald", Account.hashCleartextPassword("pw"), Optional.empty()))));

        playerSettings = mock(PlayerSettingsService.class);
        when(playerSettings.get(PlayerScrobblerSettings.AREA, ID)).thenAnswer(i -> playerState.get());
        when(playerSettings.update(eq(PlayerScrobblerSettings.AREA), eq(ID), any()))
                .thenAnswer(i -> playerState.updateAndGet((UnaryOperator<PlayerScrobblerSettings>) i.getArgument(2)));

        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(ID)).thenReturn(mailbox);
        doAnswer(i -> {
            ((Runnable) i.getArgument(0)).run();
            return null;
        }).when(mailbox).post(any());
        doAnswer(i -> ((Callable<?>) i.getArgument(0)).call()).when(mailbox).call(any());

        players = mock(Players.class);
        when(players.of(ID)).thenReturn(Optional.of(player));
        when(player.id()).thenReturn(ID);
        when(player.playback()).thenReturn(Optional.of(playback));
        when(playback.playingSong()).thenReturn(song);
        when(song.getTrack()).thenAnswer(i -> playing.get());
        when(song.getDuration()).thenReturn(300.0);
        Contributor artist = mock(Contributor.class);
        when(artist.getName()).thenReturn("Beth Gibbons");
        Album album = mock(Album.class);
        when(album.getTitle()).thenReturn("Lives Outgrown");
        when(track.getId()).thenReturn(7L);
        when(track.getUrl()).thenReturn("file:///music/tell-me.flac");
        when(track.getTitle()).thenReturn("Tell Me Who You Are Today");
        when(track.getPrimaryArtist()).thenReturn(artist);
        when(track.getAlbum()).thenReturn(album);
        when(genres.namesOfTrack(7L)).thenReturn(List.of("Art Pop"));

        when(client.submitTracks(any(), any())).thenAnswer(i -> {
            submitted.add(List.copyOf((List<QueuedTrack>) i.getArgument(1)));
            return CompletableFuture.completedFuture(true);
        });

        when(clock.millis()).thenAnswer(i -> now.get());
        scrobbler = new AudioScrobbler(players, mailboxes, store, playerSettings, client, genres,
                mock(TrackInfoMenu.class), mock(StreamInfoMenu.class), clock);
    }

    private void newSong() {
        scrobbler.onNewSong(new PlayerEvent.NewSong(ID, 0));
    }

    private void stop() {
        scrobbler.onPlaybackStateChanged(new PlayerEvent.PlaybackStateChanged(ID, PlayerEvent.Playback.STOPPED));
    }

    @Test
    void aNewSongIsNowPlayingAndASongStoppedEarlyIsNotScrobbled() {
        newSong();
        verify(client).reportNowPlaying(any(), any());

        stop();
        assertThat(submitted).isEmpty();
    }

    @Test
    void aSongWhoseGenreContainsAnIgnoredWordIsNotScrobbled() {
        store.update(AudioScrobblerSettings.AREA, s -> s.withIgnoreGenres(List.of("pop")));
        newSong();
        verify(client, never()).reportNowPlaying(any(), any());
    }

    @Test
    void lovingTheSongScrobblesItAtOnceWithTheRatingLAndNotAgainAtItsEnd() {
        newSong();

        assertThat(scrobbler.love(ID, "")).isTrue();
        assertThat(submitted).singleElement().satisfies(batch ->
                assertThat(batch).singleElement().satisfies(t -> {
                    assertThat(t.loved()).isTrue();
                    assertThat(t.title()).isEqualTo("Tell Me Who You Are Today");
                }));
        assertThat(playerState.get().queue()).isEmpty();       // Last.fm took it

        stop();
        assertThat(submitted).hasSize(1);
    }

    @Test
    void anotherSongOrNoAccountIsNotLoved() {
        newSong();
        assertThat(scrobbler.love(ID, "file:///music/other.flac")).isFalse();

        playerState.set(new PlayerScrobblerSettings(Optional.empty(), List.of()));
        assertThat(scrobbler.love(ID, "")).isFalse();
        assertThat(submitted).isEmpty();
    }

    @Test
    void theTrackInfoOfThePlayingSongOffersToLoveIt() {
        newSong();
        MenuContext context = new MenuContext(player, false);

        Track other = mock(Track.class);
        when(other.getUrl()).thenReturn("file:///music/other.flac");
        assertThat(scrobbler.loveEntry(context, other.getUrl())).isEmpty();

        List<DisplayEntry> items = scrobbler.loveEntry(context, track.getUrl());
        assertThat(items).singleElement().isInstanceOf(DisplayEntry.Lazy.class);
        DisplayEntry.Lazy love = (DisplayEntry.Lazy) items.getFirst();
        assertThat(love.title()).isEqualTo(MenuText.token("PLUGIN_AUDIOSCROBBLER_LOVE_TRACK"));

        assertThat(love.items().get()).containsExactly(new DisplayEntry.Text(MenuText.token("PLUGIN_AUDIOSCROBBLER_TRACK_LOVED")));
        assertThat(submitted).singleElement().satisfies(batch -> assertThat(batch.getFirst().loved()).isTrue());
    }

    @Test
    void aDisconnectEndsTheSessionInThePlayersMailbox() {
        newSong();
        scrobbler.onDisconnected(new PlayerEvent.Disconnected(ID));
        verify(mailbox).post(any());
    }

    // =================================================================================================================
    // love comes from any thread, the session is only touched in the player's mailbox
    // =================================================================================================================

    /** The next song, on another file */
    private Track nextTrack() {
        Track next = mock(Track.class);
        Contributor artist = mock(Contributor.class);
        when(artist.getName()).thenReturn("Beth Gibbons");
        when(next.getId()).thenReturn(8L);
        when(next.getUrl()).thenReturn("file:///music/floating-on-a-moment.flac");
        when(next.getTitle()).thenReturn("Floating on a Moment");
        when(next.getPrimaryArtist()).thenReturn(artist);
        return next;
    }

    /**
     * The track info's entry is opened on a thread of the HTTP server (trackinfo items needs no player) while the
     * player's mailbox is busy and the next song waits there: love waits for the mailbox, so it never meets the end
     * of the song half-way; it comes after the next song and finds the song it was opened for ended
     */
    @Test
    void loveFromAnotherThreadWaitsForThePlayersMailbox() throws Exception {
        PlayerMailboxes mailboxes = new PlayerMailboxes();
        AudioScrobbler scrobbler = new AudioScrobbler(players, mailboxes, store, playerSettings, client, genres,
                mock(TrackInfoMenu.class), mock(StreamInfoMenu.class));
        try {
            PlayerMailbox mailbox = mailboxes.of(ID);
            mailbox.run(() -> scrobbler.onNewSong(new PlayerEvent.NewSong(ID, 0)));

            CountDownLatch busy = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            mailbox.post(() -> {
                busy.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            busy.await();
            playing.set(nextTrack());
            mailbox.post(() -> scrobbler.onNewSong(new PlayerEvent.NewSong(ID, 1)));

            CompletableFuture<Boolean> loved = CompletableFuture.supplyAsync(
                    () -> scrobbler.love(ID, "file:///music/tell-me.flac"));
            Thread.sleep(100);
            assertThat(loved).isNotDone();   // waits for the mailbox
            release.countDown();

            assertThat(loved.get(5, TimeUnit.SECONDS)).isFalse();   // the song it was opened for has ended
            mailbox.run(() -> { });
            assertThat(submitted).isEmpty();   // heard too briefly for a scrobble, and not loved
        } finally {
            mailboxes.shutdown();
        }
    }

    private static QueuedTrack queued(String title) {
        return new QueuedTrack("Beth Gibbons", title, Optional.of("Lives Outgrown"), 1, 200, 1_000, "P", false);
    }

    private void accountChanges(Optional<String> to) {
        PlayerScrobblerSettings before = playerState.get();
        PlayerScrobblerSettings after = playerState.updateAndGet(s -> s.withAccount(to));
        scrobbler.onAccountChanged(new SettingsChanged.PerPlayer<>(ID, PlayerScrobblerSettings.AREA, before, after));
    }

    /** Perl: changeAccount($client, 0) — the playing song is not scrobbled, the queue goes */
    @Test
    void noAccount_theSongThatPlaysIsNotScrobbled_andTheQueueGoes() {
        playerState.updateAndGet(s -> s.withQueue(List.of(queued("One"), queued("Two"))));
        newSong();

        accountChanges(Optional.empty());
        assertThat(playerState.get().queue()).isEmpty();

        // the song that played is gone: back on the account, there is nothing to love (scrobble) of it
        accountChanges(Optional.of("harald"));
        assertThat(scrobbler.love(ID, "")).isFalse();
        assertThat(submitted).isEmpty();
    }

    /** Perl: changeAccount — another account keeps only the latest queued song */
    @Test
    void anotherAccount_keepsOnlyTheLatestQueuedSong() {
        playerState.updateAndGet(s -> s.withQueue(List.of(queued("One"), queued("Two"))));
        accountChanges(Optional.of("other"));
        assertThat(playerState.get().queue()).containsExactly(queued("Two"));
    }

    // =================================================================================================================
    // one submission at a time (P12-05)
    // =================================================================================================================

    /** Last.fm answers only when the test says so: the answers still to come, in the order they were asked */
    @SuppressWarnings("unchecked")
    private List<CompletableFuture<Boolean>> lastFmAnswersLater() {
        List<CompletableFuture<Boolean>> answers = Collections.synchronizedList(new ArrayList<>());
        doAnswer(i -> {
            submitted.add(List.copyOf((List<QueuedTrack>) i.getArgument(1)));
            CompletableFuture<Boolean> answer = new CompletableFuture<>();
            answers.add(answer);
            return answer;
        }).when(client).submitTracks(any(), any());
        return answers;
    }

    /** The song that plays now is the next one, and it is loved: it goes into the queue and is submitted */
    private void nextSongIsLoved() {
        playing.set(nextTrack());
        newSong();
        assertThat(scrobbler.love(ID, "")).isTrue();
    }

    /**
     * A song that ends while Last.fm has not yet answered for the one before waits in the queue: each song goes to
     * Last.fm once, the waiting one after the answer
     */
    @Test
    void aSubmissionWaitsForTheOneBefore_eachSongGoesOnce() {
        List<CompletableFuture<Boolean>> answers = lastFmAnswersLater();
        newSong();
        scrobbler.love(ID, "");
        nextSongIsLoved();
        assertThat(submitted).hasSize(1);

        answers.getFirst().complete(true);
        assertThat(submitted).extracting(batch -> batch.stream().map(QueuedTrack::title).toList())
                .containsExactly(List.of("Tell Me Who You Are Today"), List.of("Floating on a Moment"));
        answers.get(1).complete(true);
        assertThat(playerState.get().queue()).isEmpty();
    }

    /** More than one batch waits (Last.fm could not be reached): after the first batch the next goes at once */
    @Test
    void aQueueOfMoreThanOneBatchGoesBatchAfterBatch() {
        List<CompletableFuture<Boolean>> answers = lastFmAnswersLater();
        List<QueuedTrack> waiting = new ArrayList<>();
        for (int i = 0; i < 59; i++) waiting.add(queued("Song " + i));
        playerState.updateAndGet(s -> s.withQueue(waiting));
        newSong();
        scrobbler.love(ID, "");

        answers.getFirst().complete(true);
        assertThat(submitted).extracting(List::size).containsExactly(50, 10);
        answers.get(1).complete(true);
        assertThat(playerState.get().queue()).isEmpty();
    }

    /** Last.fm fails (here with an exception): the songs stay in the queue and go with the next song, not before */
    @Test
    void afterAFailureTheQueueGoesWithTheNextSong() {
        List<CompletableFuture<Boolean>> answers = lastFmAnswersLater();
        newSong();
        scrobbler.love(ID, "");
        answers.getFirst().completeExceptionally(new IllegalStateException("broken"));
        assertThat(submitted).hasSize(1);
        assertThat(playerState.get().queue()).hasSize(1);

        nextSongIsLoved();
        assertThat(submitted).hasSize(2);
        assertThat(submitted.get(1)).extracting(QueuedTrack::title)
                .containsExactly("Tell Me Who You Are Today", "Floating on a Moment");
    }

    // =================================================================================================================
    // radio (P12-03; Perl: newsongCallback and checkScrobble with getMetadataFor of the stream)
    // =================================================================================================================

    private static final RemoteEntry STATION = RemoteEntry.of("http://radio.example/fm4.mp3");

    /** The player plays a radio station (a stream without a duration) */
    private void radioPlays() {
        when(song.isRemote()).thenReturn(true);
        when(song.isLive()).thenReturn(true);
        when(song.getDuration()).thenReturn(0.0);
        when(song.getItem()).thenReturn(STATION);
        playing.set(null);
    }

    /** The stream tells a new title; the HTTP handler reads it as "Artist - Title" if it has one " - " */
    private void streamTitle(String artist, String title) {
        when(playback.remoteMetadata(STATION)).thenReturn(Optional.of(
                new RemoteMetadata(artist, title, null, null, "MP3 Radio", null)));
        scrobbler.onStreamTitleChanged(new PlayerEvent.StreamTitleChanged(ID, artist + " - " + title));
    }

    private void includeRadio(boolean include) {
        store.update(AudioScrobblerSettings.AREA, s -> s.withIncludeRadio(include));
    }

    @Test
    void theTitleOfAStreamCanBeLoved_ifTheRadioIsScrobbled() {
        radioPlays();
        MenuContext context = new MenuContext(player, false);

        includeRadio(false);
        streamTitle("Portishead", "Roads");
        assertThat(scrobbler.loveEntry(context, STATION.url())).isEmpty();

        includeRadio(true);
        streamTitle("Portishead", "Glory Box");
        assertThat(scrobbler.loveEntry(context, STATION.url())).hasSize(1);
    }

    /** The station starting is no song yet (Perl: the newsong of the station without a duration is ignored) */
    @Test
    void theStartOfAStationIsNoSong() {
        includeRadio(true);
        radioPlays();
        when(playback.remoteMetadata(STATION)).thenReturn(Optional.of(
                new RemoteMetadata(null, "FM4", null, null, "MP3 Radio", null)));
        newSong();
        verify(client, never()).reportNowPlaying(any(), any());
    }

    /**
     * A title of the stream is Now Playing, and when the next title comes after 30 seconds or more, it is scrobbled
     * with the source R and without a duration
     */
    @Test
    void aTitleOfTheStreamHeardFor30SecondsIsScrobbledAsRadio() {
        includeRadio(true);
        radioPlays();
        newSong();
        streamTitle("Portishead", "Roads");
        verify(client).reportNowPlaying(any(), eq(new QueuedTrack("Portishead", "Roads", Optional.empty(), 0, 0,
                now.get() / 1000, "R", false)));

        now.addAndGet(30_000);
        streamTitle("Massive Attack", "Teardrop");
        assertThat(submitted).singleElement().satisfies(batch -> assertThat(batch).singleElement().satisfies(t -> {
            assertThat(t.title()).isEqualTo("Roads");
            assertThat(t.source()).isEqualTo("R");
            assertThat(t.durationSeconds()).isZero();
        }));
    }

    /** A title shorter than 30 seconds in the stream is not scrobbled */
    @Test
    void aTitleOfTheStreamHeardBrieflyIsNotScrobbled() {
        includeRadio(true);
        radioPlays();
        newSong();
        streamTitle("Portishead", "Roads");
        now.addAndGet(29_000);
        streamTitle("Massive Attack", "Teardrop");
        assertThat(submitted).isEmpty();
    }

    /** A title without " - " has no artist: neither Now Playing nor scrobbled (Perl: artist and title needed) */
    @Test
    void aTitleOfTheStreamWithoutArtistIsNoSong() {
        includeRadio(true);
        radioPlays();
        newSong();
        streamTitle(null, "Die Morgenshow");
        verify(client, never()).reportNowPlaying(any(), any());
        assertThat(scrobbler.love(ID, "")).isFalse();
    }

    /**
     * Without "include radio" (the default) a title of the stream is Now Playing but not scrobbled — unless it is
     * loved (Perl: checkScrobble ignores R unless the rating is L)
     */
    @Test
    void withoutRadio_aTitleIsNotScrobbled_butLovingItIs() {
        radioPlays();
        newSong();
        streamTitle("Portishead", "Roads");
        verify(client).reportNowPlaying(any(), any());
        now.addAndGet(30_000);
        streamTitle("Massive Attack", "Teardrop");
        assertThat(submitted).isEmpty();

        assertThat(scrobbler.love(ID, STATION.url())).isTrue();
        assertThat(submitted).singleElement().satisfies(batch -> assertThat(batch).singleElement().satisfies(t -> {
            assertThat(t.title()).isEqualTo("Teardrop");
            assertThat(t.loved()).isTrue();
            assertThat(t.source()).isEqualTo("R");
        }));
    }
}
