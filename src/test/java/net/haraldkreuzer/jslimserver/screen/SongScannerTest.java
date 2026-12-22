package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.Slider;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The song scanner (Perl: Slim::Plugin::SongScanner::Plugin) on a real Player with a mocked display and playback */
class SongScannerTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:02");

    private final Display display = mock(Display.class);
    private final Playback playback = mock(Playback.class);
    @SuppressWarnings("unchecked")
    private final PlaybackEngine<Song> engine = mock(PlaybackEngine.class);
    private final Song song = mock(Song.class);
    private final RemoteFiles remoteFiles = mock(RemoteFiles.class);
    private final List<Runnable> timers = new ArrayList<>();
    /** runs the steps of the player as they run when it plays: in its mailbox */
    private final PlayerMailboxes steps = new PlayerMailboxes();
    private Player player;
    private SongScanner scanner;

    @BeforeEach
    void setUp() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        PlayerSettingsService settings = mock(PlayerSettingsService.class);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        Widgets widgets = new Widgets(mock(Buttons.class), settings, mailboxes, null, TestTexts.TRANSLATIONS,
                TestTexts.DATE_FORMATS);
        scanner = new SongScanner(widgets, TestTexts.TRANSLATIONS, mailboxes, remoteFiles);
        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        inMailbox(() -> player.playback(playback));
        when(display.displayWidth()).thenReturn(320);
        when(display.sliderBar(anyInt(), anyDouble(), anyDouble(), anyBoolean(), anyBoolean(), any())).thenReturn("bar");
        when(playback.engine()).thenReturn(engine);
        when(playback.playingSong()).thenReturn(song);
        when(playback.playingSongElapsed()).thenReturn(30.0);
        when(song.getDuration()).thenReturn(300.0);
        when(song.canSeek()).thenReturn(true);
        ScreenStack.of(player).push(screen("playlist"));
    }

    private static Screen screen(String name) {
        return new Screen() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        };
    }

    @AfterEach
    void stop() {
        steps.shutdown();
    }

    private void inMailbox(Runnable step) {
        steps.of(ID).run(step);
    }

    /** a button of the player in the scanner's mode, handled in its mailbox like a key press from the device */
    private void press(String button) {
        inMailbox(() -> scannerMode().button(button));
    }

    /** The scanner's mode below the bar */
    private Screen scannerMode() {
        return ScreenStack.of(player).all().get(1);
    }

    private Slider bar() {
        return (Slider) ScreenStack.of(player).all().getFirst();
    }

    @Test
    void holdingFwdOrRewInItsModeMovesTheBar() {
        verify(remoteFiles).addModeDefaultMapping(SongScanner.NAME, Map.of("fwd.repeat", "song_scanner_fwd",
                "rew.repeat", "song_scanner_rew", "fwd.hold", "dead", "rew.hold", "dead"), true);
    }

    @Test
    void itOpensTheBarAtTheSongsTime() {
        inMailbox(() -> scanner.open(player));
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Bar");
        assertThat(scannerMode().name()).isEqualTo(SongScanner.NAME);
        assertThat(bar().value()).isEqualTo(30.0);
    }

    @Test
    void playGoesToTheSelectedTime_resumesAPausedSong_andLeaves() {
        when(playback.isPaused()).thenReturn(true);
        inMailbox(() -> scanner.open(player));
        press("jump_fwd");
        press("jump_fwd");
        press("jump_rew");
        verify(playback, never()).jumpToTime(anyDouble());
        press("play");
        verify(playback).jumpToTime(40.0);
        verify(playback).resume();
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
    }

    @Test
    void rightLeavesWithoutAMove_withoutGoingAnywhere() {
        inMailbox(() -> scanner.open(player));
        press("right");
        verify(playback, never()).jumpToTime(anyDouble());
        verify(playback, never()).resume();
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
    }

    @Test
    void aScreenOverTheBarEndsIt_theScreenComesOverTheOneBelow() {
        inMailbox(() -> scanner.open(player));
        press("jump_fwd");
        inMailbox(() -> ScreenStack.of(player).push(screen("volume")));
        verify(playback).jumpToTime(40.0);
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).containsExactly("volume", "playlist");
    }

    @Test
    void pauseAppliesTheMove_andPausesOrResumes_staying() {
        inMailbox(() -> scanner.open(player));
        press("jump_fwd");
        press("pause");
        verify(playback).jumpToTime(40.0);
        verify(playback).pause();
        when(playback.isPaused()).thenReturn(true);
        press("pause");
        verify(playback).resume();
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Bar");
    }

    @Test
    void jumpsStopTwoJumpsBeforeTheEnd_andAtTheStart() {
        when(song.getDuration()).thenReturn(45.0);
        inMailbox(() -> scanner.open(player));
        press("jump_fwd");    // 30 + 20 is not below 45
        assertThat(bar().value()).isEqualTo(30.0);
        when(playback.playingSongElapsed()).thenReturn(5.0);
        inMailbox(() -> scanner.open(player));
        press("jump_rew");
        press("play");
        verify(playback).jumpToTime(0.0);
    }

    @Test
    void holdingFwdMovesTheBarOnlyAfterTheFirstTicks() {
        inMailbox(() -> scanner.open(player));
        double start = bar().value();
        press("song_scanner_fwd");
        assertThat(bar().value()).isEqualTo(start);
    }

    @Test
    void anotherSongClosesIt() {
        inMailbox(() -> scanner.open(player));
        when(playback.playingSong()).thenReturn(mock(Song.class));
        inMailbox(timers.removeFirst());
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
    }

    @Test
    void theTickKeepsItOpen_andFollowsTheSong() {
        inMailbox(() -> scanner.open(player));
        when(playback.playingSongElapsed()).thenReturn(35.0);
        inMailbox(timers.removeFirst());
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Bar");
        assertThat(bar().value()).isEqualTo(35.0);
        assertThat(timers).hasSize(1);
    }

    @Test
    void withoutASongItTellsSo_andGoesBack() {
        when(playback.playingSong()).thenReturn(null);
        inMailbox(() -> scanner.open(player));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0).isEqualTo(TestTexts.TRANSLATIONS.text("SONGSCANNER_ERR_NOTRACK"));
        assertThat(ScreenStack.of(player).mode()).isEqualTo(SongScanner.NAME);
        inMailbox(brief.getValue().done());
        assertThat(ScreenStack.of(player).mode()).isEqualTo("playlist");
    }

    @Test
    void aSongWithoutDurationOrSeekingCannotBeScanned() {
        when(song.getDuration()).thenReturn(0.0);
        inMailbox(() -> scanner.open(player));
        when(song.getDuration()).thenReturn(300.0);
        when(song.canSeek()).thenReturn(false);
        inMailbox(() -> scanner.open(player));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, times(2)).showBriefly(lines.capture(), any(Brief.class));
        assertThat(lines.getAllValues()).extracting(l -> l.line0).containsExactly(
                TestTexts.TRANSLATIONS.text("SONGSCANNER_ERR_UNKNOWNSIZE"),
                TestTexts.TRANSLATIONS.text("SEEK_ERROR_TYPE_NOT_SUPPORTED", ""));
    }

    @Test
    void theTimeOfTheBar() {
        assertThat(SongScanner.formatTime(92)).isEqualTo("01:32");
        assertThat(SongScanner.formatTime(3725.7)).isEqualTo("1:02:05");
    }
}
