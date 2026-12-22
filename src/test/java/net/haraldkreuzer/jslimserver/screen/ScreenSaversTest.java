package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmStates;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.menu.settings.SaverChoices;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The screensavers (Perl: Slim::Buttons::ScreenSaver, Common::validSavers) on a real Player of a Boom */
class ScreenSaversTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");

    private final Players players = new Players();
    private final PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
    private final Playback playback = mock(Playback.class);
    private final Display display = mock(Display.class);
    private final Buttons buttons = mock(Buttons.class);
    private final PowerScreens powerScreens = mock(PowerScreens.class);
    private final List<Object> events = new ArrayList<>();
    private final List<String> calls = new ArrayList<>();
    /** The timers given to the mailbox, with their delays */
    private final List<Runnable> timers = new ArrayList<>();
    private final List<Duration> delays = new ArrayList<>();
    /** runs the steps of the player as they run when it plays: in its mailbox */
    private final PlayerMailboxes steps = new PlayerMailboxes();
    private final NowPlaying nowPlaying;
    private final ScreenSaverCatalog catalog;
    private final ScreenSavers savers;
    private final Player player;
    private PlayerSettings settings;

    ScreenSaversTest() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            delays.add(call.getArgument(1));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);

        player = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(10, 60, ID, ""), "60");
        TestDisplays.attach(player, display);
        inMailbox(() -> player.playback(playback));
        inMailbox(() -> ScreenStack.of(player).push(named("home")));
        PlayerSettings defaults = PlayerSettings.defaults(player.profile());
        settings = defaults.withPower(defaults.power().withOn(true));
        when(settingsService.get(PlayerSettings.AREA, ID)).thenAnswer(call -> settings);
        when(settingsService.get(AlarmSettings.AREA, ID)).thenReturn(AlarmSettings.DEFAULTS);
        when(display.symbols(anyString())).thenReturn("");
        when(powerScreens.offScreen(player)).thenReturn(named(PowerScreens.OFF));

        nowPlaying = new NowPlaying(players, mock(PlayerControl.class), settingsService, buttons,
                mock(SettingsStore.class), mock(MenuScreens.class), TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        Clock clock = new Clock(settingsService, mailboxes, mock(AlarmClock.class), buttons, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        catalog = new ScreenSaverCatalog(new StaticListableBeanFactory(
                Map.of("nowPlaying", nowPlaying, "clock", clock)).getBeanProvider(ScreenSaver.class));
        savers = new ScreenSavers(catalog, players, settingsService, mailboxes, events::add,
                nowPlaying, mock(PlayerControl.class), TestHome.of(calls));
    }

    @AfterEach
    void stop() {
        steps.shutdown();
    }

    private void inMailbox(Runnable step) {
        steps.of(ID).run(step);
    }

    private static Screen named(String name) {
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

    private void savers(UnaryOperator<PlayerSettings.ScreenSavers> change) {
        settings = settings.withScreenSavers(change.apply(settings.screenSavers()));
    }

    private void idlePlaying() {
        player.idle(true);
        when(playback.isPlaying()).thenReturn(true);
    }

    private String mode() {
        return ScreenStack.of(player).mode();
    }

    // =================================================================================================================
    // A message of a client (Perl: Commands showCommand)
    // =================================================================================================================

    /** Perl: mode =~ /screensaver/i — the screensaver while playing or stopped is left, it comes back by itself */
    @Test
    void aMessageLeavesTheScreensaver() {
        inMailbox(() -> ScreenStack.of(player).push(named("SCREENSAVER.datetime")));
        inMailbox(() -> savers.leaveForMessage(player));
        assertThat(mode()).isEqualTo("home");
        inMailbox(() -> ScreenStack.of(player).push(named("screensaver")));
        inMailbox(() -> savers.leaveForMessage(player));
        assertThat(mode()).isEqualTo("home");
    }

    /** the screensaver of idle and the one of off are not matched by Perl's /screensaver/i: they stay */
    @Test
    void aMessageKeepsTheIdleAndTheOffSaver_andAnyOtherScreen() {
        inMailbox(() -> ScreenStack.of(player).push(named("IDLESAVER.datetime")));
        inMailbox(() -> savers.leaveForMessage(player));
        assertThat(mode()).isEqualTo("IDLESAVER.datetime");
        inMailbox(() -> ScreenStack.of(player).push(named("OFF.datetime")));
        inMailbox(() -> savers.leaveForMessage(player));
        assertThat(mode()).isEqualTo("OFF.datetime");
        inMailbox(() -> ScreenStack.of(player).goBack());
        inMailbox(() -> ScreenStack.of(player).goBack());
        inMailbox(() -> savers.leaveForMessage(player));
        assertThat(mode()).isEqualTo("home");
    }

    // =================================================================================================================
    // Which screensaver (Perl: ScreenSaver::screenSaver)
    // =================================================================================================================

    @Test
    void playingAndIdleShowsTheScreensaverOfPlaying() {
        idlePlaying();
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("screensaver");
    }

    @Test
    void stoppedWithNosaverStaysWhereItIs() {
        player.idle(true);
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("home");
    }

    @Test
    void stoppedTakesTheIdleFormOfASaver() {
        player.idle(true);
        savers(s -> s.withStopped("SCREENSAVER.datetime"));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("IDLESAVER.datetime");
    }

    @Test
    void notIdleNoScreensaver() {
        when(playback.isPlaying()).thenReturn(true);
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("home");
    }

    @Test
    void offShowsTheClockAtOnce() {
        settings = settings.withPower(settings.power().withOn(false));
        inMailbox(() -> ScreenStack.of(player).set(named(PowerScreens.OFF)));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("OFF.datetime");
    }

    /** Unlike Perl: "no screensaver" for off takes the shown one down */
    @Test
    void noScreensaverForOffTakesTheShownOneDown() {
        settings = settings.withPower(settings.power().withOn(false));
        inMailbox(() -> ScreenStack.of(player).set(named(PowerScreens.OFF)));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("OFF.datetime");
        savers(s -> s.withOff("nosaver"));
        inMailbox(() -> savers.check(player));
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).containsExactly(PowerScreens.OFF);
    }

    /** Unlike Perl: "no screensaver" takes the shown one down */
    @Test
    void noScreensaverTakesTheShownOneDown() {
        idlePlaying();
        savers(s -> s.withPlaying("SCREENSAVER.datetime"));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("SCREENSAVER.datetime");
        savers(s -> s.withPlaying("nosaver"));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("home");
    }

    @Test
    void offWithAnUnknownSaverShowsTheOffScreen() {
        settings = settings.withPower(settings.power().withOn(false));
        savers(s -> s.withOff("SCREENSAVER.snow"));
        inMailbox(() -> savers.check(player));
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).containsExactly(PowerScreens.OFF);

        inMailbox(() -> savers.check(player));
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).containsExactly(PowerScreens.OFF);
    }

    @Test
    void anUnknownSaverIsReplacedByTheDefault() {
        idlePlaying();
        savers(s -> s.withPlaying("SCREENSAVER.visualizer_spectrum"));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("screensaver");
    }

    @Test
    void whenPlaybackStopsTheShownSaverIsReplaced() {
        idlePlaying();
        savers(s -> s.withStopped("SCREENSAVER.datetime"));
        inMailbox(() -> savers.check(player));
        when(playback.isPlaying()).thenReturn(false);
        inMailbox(() -> savers.on(new PlayerEvent.PlaybackStateChanged(ID,PlayerEvent.Playback.STOPPED)));
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).containsExactly("IDLESAVER.datetime", "home");
    }

    @Test
    void thePlaylistSaverPutsNowPlayingUnderHomeAndCoversIt() {
        idlePlaying();
        savers(s -> s.withPlaying("playlist"));
        inMailbox(() -> savers.check(player));
        assertThat(calls).containsExactly("home NOW_PLAYING");
        assertThat(ScreenStack.of(player).all()).extracting(Screen::name).startsWith("screensaver", NowPlaying.NAME);
    }

    @Test
    void theAlarmsSaverWinsAndItLooksAgainInASecond() {
        idlePlaying();
        savers(s -> s.withAlarm("SCREENSAVER.datetime"));
        inMailbox(() -> AlarmStates.sounding(AlarmState.of(player), "a", false));
        inMailbox(() -> savers.showAlarmSaver(player));
        assertThat(mode()).isEqualTo("SCREENSAVER.datetime");
        delays.clear();

        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo("SCREENSAVER.datetime");
        assertThat(delays).contains(Duration.ofSeconds(1));

        inMailbox(() -> savers.hideAlarmSaver(player));
        assertThat(mode()).isEqualTo("home");
    }

    @Test
    void theBlockModeWaits() {
        idlePlaying();
        inMailbox(() -> ScreenStack.of(player).push(named(BlockScreen.NAME)));
        inMailbox(() -> savers.check(player));
        assertThat(mode()).isEqualTo(BlockScreen.NAME);
        assertThat(delays).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void theValidSaversOfAKind() {
        assertThat(catalog.valid(player, ScreenSaver.Kind.PLAY)).extracting(ScreenSaver::id)
                .containsExactlyInAnyOrder("screensaver", "SCREENSAVER.datetime", "playlist", "nosaver");
        assertThat(catalog.valid(player, ScreenSaver.Kind.ALARM)).extracting(ScreenSaver::id)
                .containsExactly("SCREENSAVER.datetime");
        // what the settings menu offers for the setting of the kind
        assertThat(catalog.choices(player, PlayerSetting.SAVER_ALARM))
                .containsExactly(new SaverChoices.Saver(
                        "SCREENSAVER.datetime", "SCREENSAVER_DATETIME"));
    }

    // =================================================================================================================
    // The jump back screensaver (Perl: ScreenSaver %functions)
    // =================================================================================================================

    @Test
    void doneWithPassbackGivesTheButtonToTheScreenBelow() {
        idlePlaying();
        inMailbox(() -> savers.check(player));
        inMailbox(() -> ScreenStack.of(player).top().orElseThrow().button("done_passback"));
        assertThat(mode()).isEqualTo("home");
        verify(buttons).resendButton(player);
    }

    @Test
    void passbackplaylistOnlyOverNowPlaying() {
        idlePlaying();
        inMailbox(() -> savers.check(player));
        inMailbox(() -> ScreenStack.of(player).top().orElseThrow().button("done_passbackplaylist"));
        verify(buttons, never()).resendButton(player);

        savers(s -> s.withPlaying("playlist"));
        inMailbox(() -> ScreenStack.of(player).push(nowPlaying.screen(player)));
        inMailbox(() -> ScreenStack.of(player).push(nowPlaying.screen(player, "screensaver")));
        inMailbox(() -> ScreenStack.of(player).top().orElseThrow().button("done_passbackplaylist"));
        verify(buttons).resendButton(player);
    }

    // =================================================================================================================
    // Idle and wakeup (Perl: ScreenSaver::screenSaver, wakeup)
    // =================================================================================================================

    @Test
    void aButtonStartsTheCheckAtTheTimeout() {
        inMailbox(() -> savers.wakeup(player, "play"));
        assertThat(delays).hasSize(1);
        assertThat(delays.getFirst()).isBetween(Duration.ofSeconds(29), Duration.ofSeconds(30));
        assertThat(events).isEmpty();
    }

    @Test
    void afterTheTimeoutThePlayerIsIdle_andTheSaverStarts() {
        when(playback.isPlaying()).thenReturn(true);
        inMailbox(() -> savers.wakeup(player, "play"));
        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0 - 31);
        inMailbox(timers.getLast());
        assertThat(player.idle()).isTrue();
        assertThat(events).containsExactly(new PlayerEvent.IdleChanged(ID,true));
        assertThat(mode()).isEqualTo("screensaver");
    }

    @Test
    void inTheBlockModeOrDuringAShowBrieflyItLooksAgainInASecond() {
        inMailbox(() -> savers.wakeup(player, "play"));
        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0 - 31);
        inMailbox(() -> ScreenStack.of(player).push(named(BlockScreen.NAME)));
        inMailbox(timers.getLast());
        assertThat(delays.getLast()).isEqualTo(Duration.ofSeconds(1));

        ScreenStack.of(player).pop();
        when(display.showingBriefly()).thenReturn(true);
        inMailbox(timers.getLast());
        assertThat(delays.getLast()).isEqualTo(Duration.ofSeconds(1));
        assertThat(player.idle()).isFalse();
        assertThat(events).isEmpty();
    }

    @Test
    void aButtonWakesAnIdlePlayer() {
        player.idle(true);
        inMailbox(() -> savers.wakeup(player, "play"));
        assertThat(player.idle()).isFalse();
        assertThat(events).containsExactly(new PlayerEvent.IdleChanged(ID,false));
    }

    @Test
    void brightnessAndDeadDoNotWake() {
        player.idle(true);
        inMailbox(() -> savers.wakeup(player, "brightness_toggle"));
        inMailbox(() -> savers.wakeup(player, "dead"));
        assertThat(player.idle()).isTrue();
        assertThat(timers).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aButtonLightsADarkDisplay_theDisplayCommandDoesNot() {
        settings = settings.withDisplay(settings.display().withBrightness(settings.display().brightness().withPowerOn(0)));
        inMailbox(() -> savers.wakeup(player, null));
        verify(settingsService, never()).update(eq(PlayerSettings.AREA), eq(ID), any());

        inMailbox(() -> savers.wakeup(player, "play"));
        ArgumentCaptor<UnaryOperator<PlayerSettings>> change = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(settingsService).update(eq(PlayerSettings.AREA), eq(ID), change.capture());
        assertThat(change.getValue().apply(settings).display().brightness().powerOn()).isEqualTo(1);
    }

    @Test
    void aTimeoutOfZeroNeverDims() {
        savers(s -> s.withTimeout(Duration.ZERO));
        inMailbox(() -> savers.wakeup(player, "play"));
        assertThat(timers).isEmpty();
    }
}
