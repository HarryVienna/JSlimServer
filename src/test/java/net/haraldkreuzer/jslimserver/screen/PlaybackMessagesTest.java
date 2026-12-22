package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen2Source;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.Buffering.Stage;
import net.haraldkreuzer.jslimserver.core.event.PlaybackMessage;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.NoDisplay;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The buffering status on the player's display and as popup on SqueezePlay (Perl: Player::_buffering) */
class PlaybackMessagesTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final Players players = new Players();
    private final NowPlaying nowPlaying = mock(NowPlaying.class);
    private final PlaybackMessages messages = new PlaybackMessages(players, nowPlaying, TestTexts.TRANSLATIONS);
    private final Display display = mock(Display.class);
    private final List<String> calls = new ArrayList<>();
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private Player player;

    @BeforeEach
    void setUp() {
        player = players.connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        ScreenStack.of(player).push(Screen.NONE);
        when(display.linesPerScreen()).thenReturn(2);
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    /** a step of the player — an event of its playback, the queue set up — in its mailbox, as when it plays */
    private void inMailbox(Runnable step) {
        mailboxes.of(ID).run(step);
    }

    /** a buffering that began after the last button */
    private PlayerEvent.Buffering event(Stage stage, int percent) {
        return new PlayerEvent.Buffering(ID,stage, percent, "Radio Bob",
                IrState.of(player).getLastActivity() + 10);
    }

    /** Perl: sleepCommand — the popup of the sleep time, with its icon on SqueezePlay */
    @Test
    void theSleepTimeAsPopup() {
        inMailbox(() -> messages.on(new PlayerEvent.SleepChanged(ID, Duration.ofMinutes(15))));
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().popup).isEqualTo(new Popup.Sleep(Duration.ofMinutes(15), SleepText.of(player, TEXTS)));
    }

    @Test
    void theStatusWithThePercentBlockingForASecond_andThePopup() {
        inMailbox(() -> messages.on(event(Stage.BUFFERING, 45)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0).isEqualTo(TEXTS.text("NOW_PLAYING") + " (" + TEXTS.text("BUFFERING") + " 45%)");
        assertThat(lines.getValue().line1).isEqualTo("Radio Bob");
        assertThat(brief.getValue().blockUpdate()).isTrue();
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(1));
        assertThat(brief.getValue().screen2()).isFalse();
        verify(display).setUpdateMode(0);

        // Perl: one showBriefly — the popup goes with the lines
        assertThat(brief.getValue().popup()).isEqualTo(new Popup.Song(List.of(TEXTS.text("BUFFERING") + " 45%", ""),
                Duration.ofMillis(500)));
    }

    @Test
    void connectingAndRebuffering() {
        inMailbox(() -> messages.on(event(Stage.CONNECTING, 0)));
        inMailbox(() -> messages.on(event(Stage.REBUFFERING, 80)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, times(2)).showBriefly(lines.capture(), any(Brief.class));
        assertThat(lines.getAllValues().get(0).line0).isEqualTo(TEXTS.text("NOW_PLAYING") + " (" + TEXTS.text("CONNECTING_FOR") + ")");
        assertThat(lines.getAllValues().get(1).line0).isEqualTo(TEXTS.text("NOW_PLAYING") + " (" + TEXTS.text("REBUFFERING") + " 80%)");
    }

    /** Perl: only on Now Playing, or if no button came since the buffering began */
    @Test
    void notWhileTheUserBrowses() {
        inMailbox(() -> messages.on(new PlayerEvent.Buffering(ID,Stage.BUFFERING, 45, "Radio Bob",
                IrState.of(player).getLastActivity() - 10)));
        verify(display, never()).showBriefly(any(Lines.class), any(Brief.class));

        when(nowPlaying.showingNowPlaying(player)).thenReturn(true);
        inMailbox(() -> messages.on(new PlayerEvent.Buffering(ID,Stage.BUFFERING, 46, "Radio Bob",
                IrState.of(player).getLastActivity() - 10)));
        verify(display).showBriefly(any(Lines.class), any(Brief.class));
    }

    /** Perl: with one line per screen only the status */
    @Test
    void oneLinePerScreen() {
        when(display.linesPerScreen()).thenReturn(1);
        inMailbox(() -> messages.on(event(Stage.BUFFERING, 45)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display).showBriefly(lines.capture(), any(Brief.class));
        assertThat(lines.getValue().line0).isNull();
        assertThat(lines.getValue().line1).isEqualTo(TEXTS.text("BUFFERING") + " 45%");
    }

    @Test
    void rebufferingFailedForTwoSeconds() {
        inMailbox(() -> messages.on(event(Stage.FAILED, 0)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0).isEqualTo(TEXTS.text("NOW_PLAYING") + ": " + TEXTS.text("REBUFFERING_FAILED"));
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(2));
        assertThat(brief.getValue().blockUpdate()).isFalse();
        assertThat(brief.getValue().popup()).isEqualTo(new Popup.Play(List.of(TEXTS.text("REBUFFERING_FAILED"))));
    }

    /** Perl: updateMode(0) and update — the screen again */
    @Test
    void doneDrawsTheScreenAgain() {
        inMailbox(() -> messages.on(event(Stage.DONE, 0)));
        verify(display).setUpdateMode(0);
        verify(display, never()).showBriefly(any(Lines.class), any(Brief.class));
    }

    // =================================================================================================================
    // Perl: StreamingController::_playersMessage
    // =================================================================================================================

    private PlayerEvent.Message message(PlaybackMessage message,
                                        String error, int seconds) {
        return new PlayerEvent.Message(ID,message, error, 0, Duration.ofSeconds(seconds));
    }

    private void queueWith(String title) {
        Playback playback =
                mock(Playback.class);
        when(playback.count()).thenReturn(1);
        when(playback.title(0)).thenReturn(title);
        inMailbox(() -> player.playback(playback));
    }

    /** Perl: GETTING_STREAM_INFO / the title, running to the end, 30 s, not blocking; the popup 'song' */
    @Test
    void gettingStreamInfoWithTheTitle() {
        queueWith("Radio Bob");
        inMailbox(() -> messages.on(message(PlaybackMessage.GETTING_STREAM_INFO, null, 30)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        String S = TEXTS.text("GETTING_STREAM_INFO");
        assertThat(lines.getValue().line0).isEqualTo(S);
        assertThat(lines.getValue().line1).isEqualTo("Radio Bob");
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(30));
        assertThat(brief.getValue().scrollToEnd()).isTrue();
        assertThat(brief.getValue().blockUpdate()).isFalse();

        assertThat(brief.getValue().popup())
                .isEqualTo(new Popup.Song(List.of(S, "Radio Bob"), Duration.ofSeconds(30)));
    }

    /** Perl: _errorOpening — the error token, blocking, the popup 'popupplay' */
    @Test
    void anErrorBlocks() {
        queueWith("http://dead/stream");
        inMailbox(() -> messages.on(message(PlaybackMessage.ERROR, "PROBLEM_CONNECTING", 5)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0)
                .isEqualTo(TEXTS.text("PROBLEM_CONNECTING"));
        assertThat(brief.getValue().blockUpdate()).isTrue();
        assertThat(brief.getValue().popup()).isEqualTo(new Popup.Play(
                List.of(TEXTS.text("PROBLEM_CONNECTING"), "http://dead/stream"), Duration.ofSeconds(5)));
    }

    /** Perl: use full now playing display if NOW_PLAYING message to get overlay */
    @Test
    void nowPlayingShowsTheLinesOfNowPlaying() {
        queueWith("Meds");
        Lines nowPlayingLines = Lines.builder().line0("Now Playing").line1("Meds").overlay1("x").build();
        when(nowPlaying.currentSongLines(player)).thenReturn(nowPlayingLines);
        inMailbox(() -> messages.on(message(PlaybackMessage.NOW_PLAYING, null, 30)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display).showBriefly(lines.capture(), any(Brief.class));
        assertThat(lines.getValue().line1).isEqualTo("Meds");
        assertThat(lines.getValue().overlay1).isEqualTo("x");
    }

    /** SqueezePlay (Radio, Touch): the same showBriefly, its display notifies the popup */
    @Test
    void aPlayerWithoutDisplayGetsThePopup() {
        NoDisplay none = mock(NoDisplay.class);
        TestDisplays.attach(player, none);
        inMailbox(() -> messages.on(event(Stage.BUFFERING, 45)));
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(none).showBriefly(any(Lines.class), brief.capture());
        assertThat(brief.getValue().popup()).isInstanceOf(Popup.Song.class);
    }

    // =================================================================================================================
    // Perl: playcontrolCommand, playlistJumpCommand — showBriefly(currentSongLines)
    // =================================================================================================================

    private void nowPlayingLines() {
        when(nowPlaying.currentSongLines(player)).thenReturn(Lines.builder().line0("Paused (1 of 3) ").line1("Meds")
                .build());
        when(nowPlaying.currentSongPopup(any(), any())).thenAnswer(call -> new Popup.Status("Paused", "Meds",
                PlayerStatus.Mode.PAUSE, call.getArgument(1), false));
    }

    private static Popup.Status status(Popup.Jump jump) {
        return new Popup.Status("Paused", "Meds", PlayerStatus.Mode.PAUSE, jump, false);
    }

    /** Perl: a pause — Now Playing for a second, the popup with the icon of the play mode */
    @Test
    void theStatusAfterAPauseForASecond() {
        nowPlayingLines();
        inMailbox(() -> messages.on(new PlayerEvent.StatusShown(ID,false, null, true)));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0).isEqualTo("Paused (1 of 3) ");
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(1));
        assertThat(brief.getValue().popup()).isEqualTo(status(null));
    }

    /** Perl: a jump — 2 s, the icon fwd */
    @Test
    void theStatusAfterAJumpForTwoSecondsWithItsIcon() {
        nowPlayingLines();
        inMailbox(() -> messages.on(new PlayerEvent.StatusShown(ID,true, PlayerEvent.StatusShown.IconStyle.FWD, true)));
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(any(Lines.class), brief.capture());
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(2));
        assertThat(brief.getValue().popup()).isEqualTo(status(Popup.Jump.FWD));
    }

    /** Perl: _suppressShowBriefly — the lines without a popup */
    @Test
    void withoutThePopup() {
        nowPlayingLines();
        inMailbox(() -> messages.on(new PlayerEvent.StatusShown(ID,false, null, false)));
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(any(Lines.class), brief.capture());
        assertThat(brief.getValue().popup()).isEqualTo(Popup.NONE);
    }

    /** Perl: suppressDisplay — while screen 2 of the Transporter shows Now Playing only the popup */
    @Test
    void onlyThePopupWhileScreen2ShowsNowPlaying() {
        nowPlayingLines();
        // the Transporter with extended text: a screen pushed now gets Now Playing on screen 2
        when(display.hasScreen2()).thenReturn(true);
        ScreenStack.of(player).screen2Source(new Screen2Source() {
            @Override
            public boolean showsText() {
                return true;
            }

            @Override
            public Lines lines() {
                return Lines.empty();
            }
        });
        ScreenStack.of(player).push(Screen.NONE);
        assertThat(ScreenStack.of(player).screen2ShowsNowPlaying()).isTrue();
        clearInvocations(display);

        inMailbox(() -> messages.on(new PlayerEvent.StatusShown(ID,false, null, true)));

        verify(display, never()).showBriefly(any(Lines.class), any(Brief.class));
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(1000));
        assertThat(parts.getValue().line).isNull();
        assertThat(parts.getValue().popup).isEqualTo(status(null));
    }
}
