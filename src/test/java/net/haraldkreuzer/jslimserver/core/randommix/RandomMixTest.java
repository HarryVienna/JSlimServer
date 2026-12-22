package net.haraldkreuzer.jslimserver.core.randommix;

import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Source;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.LibraryTrack;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Random Mix (Perl: Slim::Plugin::RandomPlay Mixer::playRandom, findAndAdd, Plugin::commandCallback) against a
 * mocked queue and library: what it loads and adds, when it fills up and strips, when it ends.
 */
class RandomMixTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:cc:cc:02");

    private final Players players = new Players();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final PlayerControl control = mock(PlayerControl.class);
    private final SettingsStore settingsStore = mock(SettingsStore.class);
    private final RandomMixLibrary library = mock(RandomMixLibrary.class);
    private final RandomMix mix = new RandomMix(players, mailboxes, control, settingsStore, library,
            TestTexts.TRANSLATIONS);

    private ServerSettings settings = ServerSettings.DEFAULTS;
    private final Playback playback = mock(Playback.class);
    private Player player;
    /** What Random Mix did to the queue, with its source */
    private final List<PlayerCommand> commands = new ArrayList<>();

    @AfterEach
    void stopMailboxes() {
        mailboxes.shutdown();
    }

    @BeforeEach
    void setUp() {
        player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        mailboxes.of(ID).run(() -> player.playback(playback));
        when(settingsStore.get(ServerSettings.AREA)).thenAnswer(call -> settings);
        when(control.execute(any(PlayerId.class), any())).thenAnswer(call -> {
            PlayerCommand.Internal internal = call.getArgument(1);
            assertThat(internal.source()).isEqualTo(Source.RANDOM_MIX);
            commands.add(internal.command());
            return true;
        });
        // twenty tracks, albums 1 and 2 with two tracks each
        when(library.shuffledIds(eq(MixType.TRACK), any(), any(), anyBoolean(), any()))
                .thenAnswer(call -> LongStream.rangeClosed(1, 20).boxed().toList());
        when(library.shuffledIds(eq(MixType.ALBUM), any(), any(), anyBoolean(), any())).thenReturn(List.of(1L, 2L));
        when(library.items(any(), any())).thenAnswer(call -> {
            MixType type = call.getArgument(0);
            List<Long> ids = call.getArgument(1);
            List<QueueItem> items = new ArrayList<>();
            for (long id : ids) {
                if (type.byTracks()) items.add(track(id));
                else {
                    items.add(track(id * 100 + 1));
                    items.add(track(id * 100 + 2));
                }
            }
            return items;
        });
    }

    private static LibraryTrack track(long id) {
        return new LibraryTrack(id, "file:///music/" + id + ".flac");
    }

    private static List<QueueItem> tracks(long from, long to) {
        return LongStream.rangeClosed(from, to).mapToObj(RandomMixTest::track).map(QueueItem.class::cast).toList();
    }

    /** The queue: so many entries, the one streaming now */
    private void queue(int count, int streaming) {
        when(playback.count()).thenReturn(count);
        when(playback.streamingSongIndex()).thenReturn(streaming);
    }

    private void userDid(PlayerCommand command) {
        did(command, Optional.empty());
    }

    /** What PlayerControl tells its listeners around a command */
    private void did(PlayerCommand command, Optional<Source> source) {
        mailboxes.of(ID).run(() -> {
            mix.starting(player, command, source);
            mix.executed(player, command, source);
        });
    }

    @Test
    void aTrackMixLoadsTheFirstTrackAndAddsTheOthers() {
        // Perl: findAndAdd — loadtracks track.id= for the first, addtracks for the rest; newtracks 10
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);

        assertThat(commands).containsExactly(
                new PlayerCommand.Load(tracks(1, 1), null, null, false, Origin.LIBRARY, null),
                new PlayerCommand.Add(tracks(2, 10), Origin.LIBRARY));
        assertThat(mix.active(ID)).hasValue(MixType.TRACK);
        verify(playback).modified(false);
    }

    @Test
    void anAlbumMixLoadsOneWholeAlbum() {
        queue(0, 0);
        mix.start(ID, MixType.ALBUM, null, 20.0);

        assertThat(commands).containsExactly(
                new PlayerCommand.Load(List.of(track(101), track(102)), null, null, false, Origin.LIBRARY, 20.0));
        assertThat(mix.active(ID)).hasValue(MixType.ALBUM);
    }

    @Test
    void theGenresOfTheCallGoToTheFilter() {
        settings = settings.withRandomMix(settings.randomMix().withExcludedGenres(Set.of("Pop")));
        queue(0, 0);
        mix.start(ID, MixType.TRACK, Set.of("Rock"), null);
        verify(library).genreIds(Set.of("Rock"), Set.of("Pop"));
    }

    @Test
    void aYearMixTakesTheTracksOfARandomYear() {
        when(library.shuffledYears(any(), any())).thenReturn(List.of(1977, 1990));
        when(library.shuffledIds(eq(MixType.YEAR), any(), eq(1977), anyBoolean(), any())).thenReturn(List.of(5L, 6L));
        queue(0, 0);

        mix.start(ID, MixType.YEAR, null, null);

        assertThat(commands).containsExactly(
                new PlayerCommand.Load(tracks(5, 5), null, null, false, Origin.LIBRARY, null),
                new PlayerCommand.Add(tracks(6, 6), Origin.LIBRARY));
    }

    @Test
    void aNewSongNearTheEndFillsUpToTheNewTracks() {
        // Perl: commandCallback newsong — Bug 16890: near the end of the queue at once; playRandom addOnly
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        commands.clear();
        queue(10, 6);   // 3 tracks after the streaming one, 10 - 6 = 4 is not more than 10 / 2

        mix.onNewSong(new PlayerEvent.NewSong(ID,6));

        assertThat(commands).containsExactly(
                new PlayerCommand.Add(tracks(11, 11), Origin.LIBRARY),
                new PlayerCommand.Add(tracks(12, 17), Origin.LIBRARY));
    }

    @Test
    void aNewSongFarFromTheEndFillsUpLater() {
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        commands.clear();
        queue(10, 1);

        mix.onNewSong(new PlayerEvent.NewSong(ID,1));

        assertThat(commands).isEmpty();
        assertThat((Object) RandomMixState.of(player).refillTimer).isNotNull();
    }

    @Test
    void thePlayedTracksBeyondTheOldTracksGo() {
        // Perl: "Stripping off completed track(s)" — oldtracks 10
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        commands.clear();
        queue(22, 12);

        mix.onNewSong(new PlayerEvent.NewSong(ID,12));

        assertThat(commands).startsWith(new PlayerCommand.Delete(0), new PlayerCommand.Delete(0));
    }

    @Test
    void anAlbumMixAddsTheNextAlbumWhenTheLastHasPlayed() {
        queue(0, 0);
        mix.start(ID, MixType.ALBUM, null, null);
        commands.clear();
        queue(2, 1);   // the last track of the album streams

        mix.onNewSong(new PlayerEvent.NewSong(ID,1));

        assertThat(commands).containsExactly(new PlayerCommand.Add(List.of(track(201), track(202)), Origin.LIBRARY));
    }

    @Test
    void theUsersLoadOrClearEndsTheMix() {
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        userDid(new PlayerCommand.Load(tracks(50, 50), 0, null, false, Origin.ITEM));
        assertThat(mix.active(ID)).isEmpty();

        mix.start(ID, MixType.TRACK, null, null);
        userDid(new PlayerCommand.Clear());
        assertThat(mix.active(ID)).isEmpty();
    }

    @Test
    void theMixEndsBeforeTheLoadRuns_soTheNewQueuePlaysWithTheShuffleMode() {
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        mailboxes.of(ID).run(() -> mix.starting(player,
                new PlayerCommand.Load(tracks(50, 50), 0, null, false, Origin.ITEM), Optional.empty()));
        assertThat(mix.inhibitsShuffle(ID)).isFalse();
    }

    @Test
    void theAlarmClocksLoadEndsTheMixToo() {
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        did(new PlayerCommand.Load(tracks(50, 50), 0, null, false, Origin.ITEM), Optional.of(Source.ALARM));
        assertThat(mix.active(ID)).isEmpty();
    }

    @Test
    void loadingARandomplayUrlOrTheMixsOwnCommandsDoNotEndIt() {
        // Perl: commandCallback — _item =~ /^randomplay:/; source PLUGIN_RANDOMPLAY
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        userDid(new PlayerCommand.Load(List.of(RemoteEntry.of("randomplay://track")), 0, null, false, Origin.ITEM));
        did(new PlayerCommand.Clear(), Optional.of(Source.RANDOM_MIX));
        did(new PlayerCommand.Load(List.of(RemoteEntry.of("randomplay://album")), 0, null, false, Origin.ITEM),
                Optional.of(Source.ALARM));
        assertThat(mix.active(ID)).hasValue(MixType.TRACK);
    }

    @Test
    void stopEndsTheMixAndShuffleIsOffWhileItRuns() {
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        assertThat(mix.inhibitsShuffle(ID)).isTrue();

        mix.stop(ID);

        assertThat(mix.active(ID)).isEmpty();
        assertThat(mix.inhibitsShuffle(ID)).isFalse();
    }

    @Test
    void withoutContinuousTheMixIsAOneOff() {
        settings = settings.withRandomMix(settings.randomMix().withContinuous(false));
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        assertThat(mix.active(ID)).isEmpty();
        assertThat(commands).hasSize(2);
    }

    @Test
    void newGenresMakeEveryMixShuffleAnew() {
        queue(0, 0);
        mix.start(ID, MixType.TRACK, null, null);
        assertThat(RandomMixState.of(player).ids).isNotEmpty();
        ServerSettings after = settings.withRandomMix(settings.randomMix().withExcludedGenres(Set.of("Pop")));

        mix.onSettings(new SettingsChanged.Global<>(ServerSettings.AREA, settings, after));
        mailboxes.of(ID).run(() -> { });

        assertThat(RandomMixState.of(player).ids).isEmpty();
    }
}
