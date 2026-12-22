package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import java.util.concurrent.Callable;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.TestStreamDevices;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayMode;

/** Now Playing (Perl: Slim::Buttons::Playlist, Player::currentSongLines) on a real Player with a mocked queue */
class NowPlayingTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Players players = new Players();
    private final PlayerControl control = mock(PlayerControl.class);
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final Playback playback = mock(Playback.class);
    private final Display display = mock(Display.class);
    private final List<String> calls = new ArrayList<>();
    private final NowPlaying nowPlaying = new NowPlaying(players, control, settings, mock(Buttons.class), store(),
            menuScreens(), TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private Player player;

    /** The track info: noted, nothing shown */
    private MenuScreens menuScreens() {
        MenuScreens screens = mock(MenuScreens.class);
        doAnswer(call -> {
            calls.add("trackInfo");
            return Optional.empty();
        }).when(screens).queuedTrackInfo(any(), anyInt());
        return screens;
    }

    private static SettingsStore store() {
        var store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        return store;
    }

    @BeforeEach
    void setUp() {
        player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        inMailbox(() -> player.playback(playback));
        ScreenStack.of(player).push(Screen.NONE);
        PlayerSettings defaults = PlayerSettings.defaults(DeviceProfile.CLIENT);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(defaults.withPower(defaults.power().withOn(true)));
        when(playback.count()).thenReturn(3);
        when(playback.playingSongIndex()).thenReturn(1);
        when(playback.title(anyInt())).thenAnswer(call -> "Song " + call.getArgument(0));
        when(playback.isPlaying()).thenReturn(true);
        when(display.symbols(anyString())).thenReturn("♪");
    }

    private Lines lastDrawn() {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        return lines.getValue();
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    /** a step of the player — a button, an event of its playback — in its mailbox, as when it plays */
    private void inMailbox(Runnable step) {
        mailboxes.of(ID).run(step);
    }

    /** what the player shows, read in its mailbox */
    private <T> T read(Callable<T> query) {
        return mailboxes.of(ID).call(query);
    }

    private void press(Screen screen, String button) {
        inMailbox(() -> screen.button(button));
    }

    /** Now Playing opened on the player */
    private Screen push() {
        return mailboxes.of(ID).call(() -> {
            Screen screen = nowPlaying.screen(player);
            ScreenStack.of(player).push(screen);
            return screen;
        });
    }

    @Test
    void screen2OfAStream_theStationWhileItTellsATitle_elseItsArtist() {
        RemoteEntry station = RemoteEntry.of("http://radio.example/live");
        when(display.showExtendedText()).thenReturn(true);
        when(playback.item(anyInt())).thenReturn(station);
        when(playback.remoteMetadata(station)).thenReturn(Optional.of(
                new RemoteMetadata("Portishead", "Roads", "Dummy", null, null, null)));

        // the playing one: the name of the station, as screen 1 shows what plays on it
        when(playback.remoteTitle(station)).thenReturn("My Station");
        assertThat(read(() -> nowPlaying.currentSongLines(player)).screen2)
                .extracting(lines -> lines.line0, lines -> lines.line1).containsExactly(null, "My Station");

        // screen 1 shows the name already
        when(playback.remoteTitle(station)).thenReturn("Song 1");
        assertThat(read(() -> nowPlaying.currentSongLines(player)).screen2)
                .extracting(lines -> lines.line0, lines -> lines.line1).containsExactly("Dummy", "Portishead");

        // a browsed entry: always album and artist
        Screen screen = push();
        press(screen, "down");
        assertThat(lastDrawn().screen2)
                .extracting(lines -> lines.line0, lines -> lines.line1).containsExactly("Dummy", "Portishead");
    }

    @Test
    void itShowsThePlayingSong() {
        push();
        Lines lines = lastDrawn();
        assertThat(lines.line0).isEqualTo(TEXTS.text("PLAYING") + " (2 " + TEXTS.text("OUT_OF") + " 3) ");
        assertThat(lines.line1).isEqualTo("Song 1");
        assertThat(lines.transition).isEqualTo(Transition.PUSH_LEFT);
        assertThat(read(() -> nowPlaying.showingNowPlaying(player))).isTrue();
    }

    @Test
    void downBrowsesTheQueue_andANewSongDoesNotMoveIt() {
        Screen screen = push();
        press(screen, "down");
        assertThat(lastDrawn().line0).isEqualTo(TEXTS.text("CURRENT_PLAYLIST"));
        assertThat(lastDrawn().line1).isEqualTo("Song 2");
        assertThat(lastDrawn().transition).isEqualTo(Transition.PUSH_DOWN);
        assertThat(read(() -> nowPlaying.showingNowPlaying(player))).isFalse();

        inMailbox(() -> nowPlaying.on(new PlayerEvent.PlaylistRefresh(ID,null, false)));
        assertThat(read(() -> nowPlaying.browseIndex(player))).isEqualTo(2);
    }

    /** Perl: _Playing — a new song brings the screen to the playing song, unless it browses */
    @Test
    void aNewSongMovesTheScreenThatFollowsThePlayingSong() {
        push();
        when(playback.playingSongIndex()).thenReturn(2);
        inMailbox(() -> nowPlaying.on(new PlayerEvent.NewSong(ID, 2)));
        assertThat(read(() -> nowPlaying.browseIndex(player))).isEqualTo(2);
    }

    /** Perl: nowPlayingModeLines with fullness — $client->usage(), the decode buffer's fullness in percent */
    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void theFullnessModeShowsHowFullTheBufferIs() {
        PlayerSettings defaults = PlayerSettings.defaults(DeviceProfile.CLIENT);
        PlayerSettings on = defaults.withPower(defaults.power().withOn(true));
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(on.withDisplay(on.display().withPlaying(
                new PlayerSettings.Display.Modes(0, List.of(1)))));
        when(display.modes()).thenReturn(List.of(new DisplayMode(List.of("none"), 0, 0, 320, new int[0]),
                new DisplayMode(List.of("SETUP_SHOWBUFFERFULLNESS"), 0, 0, 320, true, false, new int[0])));
        StreamDevice stream = mock(StreamDevice.class);
        when(stream.bufferUsage()).thenReturn(0.42);
        TestStreamDevices.attach(player, stream);
        when(playback.engine()).thenReturn((PlaybackEngine) mock(PlaybackEngine.class));
        push();
        assertThat(lastDrawn().overlay0).isEqualTo(" 42%");
    }

    @Test
    void followingThePlayingSong_aRefreshMovesIt() {
        push();
        when(playback.playingSongIndex()).thenReturn(2);
        inMailbox(() -> nowPlaying.on(new PlayerEvent.PlaylistRefresh(ID,null, false)));
        assertThat(read(() -> nowPlaying.browseIndex(player))).isEqualTo(2);
    }

    @Test
    void playJumpsToTheBrowsedEntry_orTogglesAPausedPlayingSong() {
        Screen screen = push();
        press(screen, "down");
        press(screen, "play");
        verify(control).execute(ID,new PlayerCommand.Jump(2, false, false));

        Screen playing = push();
        when(playback.isPaused()).thenReturn(true);
        press(playing, "play");
        verify(control).execute(ID,new PlayerCommand.Pause(null));
    }

    @Test
    void addDeletesTheBrowsedEntry() {
        Screen screen = push();
        press(screen, "up");
        press(screen, "add");
        verify(control).execute(ID,new PlayerCommand.Delete(0));
        verify(display).showBriefly(any(DisplayParts.class), eq(0));
    }

    @Test
    void rightOpensTheTrackInfo_leftGoesBack() {
        Screen screen = push();
        press(screen, "right");
        assertThat(calls).containsExactly("trackInfo");
        press(screen, "left");
        assertThat(ScreenStack.of(player).mode()).isEqualTo(Screen.NONE.name());
    }

    @Test
    void aPlayerThatIsOffShowsStopped() {
        PlayerSettings defaults = PlayerSettings.defaults(DeviceProfile.CLIENT);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(defaults.withPower(defaults.power().withOn(false)));
        push();
        assertThat(lastDrawn().line0).startsWith(TEXTS.text("STOPPED"));
    }

    @Test
    void anEmptyQueueShowsNothing() {
        when(playback.count()).thenReturn(0);
        push();
        assertThat(lastDrawn().line0).isEqualTo(TEXTS.text("NOW_PLAYING"));
        assertThat(lastDrawn().line1).isEqualTo(TEXTS.text("NOTHING"));
    }

    @Test
    void aNumberKeyJumpsInTheQueue_andTheScreenNoLongerFollows() {
        Screen screen = push();
        press(screen, "numberScroll_3");
        assertThat(read(() -> nowPlaying.browseIndex(player))).isEqualTo(2);
        assertThat(read(() -> nowPlaying.showingNowPlaying(player))).isFalse();
    }

    @Test
    void theItemIsTheBrowsedSong() {
        when(playback.playable(1)).thenReturn(Optional.of(Playable.audio("http://radio", "Radio")));
        Screen screen = push();
        assertThat(read(() -> screen.item())).hasValue(Playable.audio("http://radio", "Radio"));
    }

    /** What a held preset button saves when the screen has nothing selected (Presets#save) */
    @Test
    void thePlayingSongIsTheEntryAtThePlayingIndex() {
        when(playback.playable(1)).thenReturn(Optional.of(Playable.audio("http://radio", "Radio")));
        assertThat(read(() -> nowPlaying.playingSong(player))).hasValue(Playable.audio("http://radio", "Radio"));
    }

    @Test
    void anEmptyQueueHasNoPlayingSongToSave() {
        when(playback.count()).thenReturn(0);
        assertThat(read(() -> nowPlaying.playingSong(player))).isEmpty();
    }
}

