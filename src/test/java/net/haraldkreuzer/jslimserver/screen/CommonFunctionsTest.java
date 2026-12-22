package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ModeFunctions;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen2Source;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.randommix.MixType;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmClock;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmStates;
import net.haraldkreuzer.jslimserver.core.favorites.Favorites;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.ir.RemoteFiles;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The common functions of the buttons (Perl: Slim::Buttons::Common %functions) on a real Player of a Boom */
class CommonFunctionsTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");

    private final Players players = new Players();
    private final PlayerControl control = mock(PlayerControl.class);
    private final PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
    private final NowPlaying nowPlaying = mock(NowPlaying.class);
    private final VolumeScreen volumeScreen = mock(VolumeScreen.class);
    private final Clock clock = mock(Clock.class);
    private final AlarmClock alarmClock = mock(AlarmClock.class);
    private final Buttons buttons = mock(Buttons.class);
    private final Presets presets = mock(Presets.class);
    private final Playback playback = mock(Playback.class);
    @SuppressWarnings("unchecked")
    private final PlaybackEngine<?> engine = mock(PlaybackEngine.class);
    private final Display display = mock(Display.class);
    private final List<String> calls = new ArrayList<>();
    private final Favorites favorites =
            mock(Favorites.class);
    private final SongScanner songScanner = mock(SongScanner.class);
    private final RandomMix randomMix = mock(RandomMix.class);
    private final ModeFunctions modeFunctions = mock(ModeFunctions.class);
    private final CommonFunctions functions = new CommonFunctions(control, settingsService, nowPlaying, volumeScreen,
            clock, alarmClock, new BlockScreen(mock(ScreenSavers.class)), new RemoteFiles(TestTexts.TRANSLATIONS), buttons, presets,
            TestHome.of(calls), TestTexts.TRANSLATIONS, favorites, songScanner, randomMix, modeFunctions);
    /** runs the functions of the player's buttons as they run when it plays: in its mailbox */
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final Player player;
    private PlayerSettings settings;

    @SuppressWarnings({"unchecked", "rawtypes"})
    CommonFunctionsTest() {
        player = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(10, 60, ID, ""), "60");
        TestDisplays.attach(player, display);
        inMailbox(() -> player.playback(playback));
        ScreenStack.of(player).push(named("home"));
        PlayerSettings defaults = PlayerSettings.defaults(player.profile());
        settings = defaults.withPower(defaults.power().withOn(true));
        when(settingsService.get(PlayerSettings.AREA, ID)).thenAnswer(call -> settings);
        when(settingsService.update(eq(PlayerSettings.AREA), eq(ID), any())).thenAnswer(call -> {
            settings = ((UnaryOperator<PlayerSettings>) call.getArgument(2)).apply(settings);
            return settings;
        });
        when(playback.engine()).thenReturn((PlaybackEngine) engine);
        when(playback.count()).thenReturn(3);
        when(nowPlaying.screen(player)).thenAnswer(call -> named(NowPlaying.NAME));
    }

    @AfterEach
    void stop() {
        mailboxes.shutdown();
    }

    private void inMailbox(Runnable step) {
        mailboxes.of(ID).run(step);
    }

    /** the function of a button, run in the player's mailbox; whether it was handled */
    private boolean run(String function) {
        return mailboxes.of(ID).call(() -> functions.run(player, function));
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

    private void verifyCommand(PlayerCommand command) {
        verify(control).execute(ID,command);
    }

    private DisplayParts brief() {
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(0));
        return parts.getValue();
    }

    /** Perl: Buttons::Common 'textsize' — a graphic display goes through the fonts of the state, back to the first */
    @Test
    void theTextSize_onAGraphicDisplay_theFonts() {
        int fonts = settings.display().fonts().active().size();
        assertThat(fonts).isGreaterThan(1);
        assertThat(run("textsize_small")).isTrue();
        assertThat(settings.display().fonts().activeCurrent()).isZero();
        run("textsize_large");
        assertThat(settings.display().fonts().activeCurrent()).isEqualTo(fonts - 1);
        run("textsize_toggle");
        assertThat(settings.display().fonts().activeCurrent()).isZero();
        assertThat(settings.display().text().doubleSize()).isFalse();
    }

    /** Perl: Buttons::Common 'textsize' — a text display switches the double size */
    @Test
    void theTextSize_onATextDisplay_theDoubleSize() {
        // the player connects again, as a text display
        assertThat(players.connect(ID, TestDevice.silent(), DeviceProfiles.of(8, 60, ID, ""), "60")).isSameAs(player);
        assertThat(player.profile().display()).isEqualTo(DeviceProfile.Display.TEXT);
        int font = settings.display().fonts().activeCurrent();
        run("textsize_toggle");
        assertThat(settings.display().text().doubleSize()).isTrue();
        run("textsize_toggle");
        assertThat(settings.display().text().doubleSize()).isFalse();
        run("textsize_large");
        assertThat(settings.display().text().doubleSize()).isTrue();
        assertThat(settings.display().fonts().activeCurrent()).isEqualTo(font);
    }

    @Test
    void unknownFunctionsAreNotCommon_andThereIsNoCommonPlay() {
        assertThat(run("unknown")).isFalse();
        assertThat(run("play")).isFalse();
    }

    /** Perl: 'modefunction' — the function of a named mode, e.g. the play button while off */
    @Test
    void modefunctionRunsTheFunctionOfTheMode() {
        assertThat(run("modefunction_off->play")).isTrue();
        verify(modeFunctions).run(player, "off->play");
    }

    @Test
    void fwdAndRew_nothingOnAnEmptyQueue() {
        inMailbox(() -> functions.run(player, "fwd"));
        verifyCommand(new PlayerCommand.Jump(1, true, false));
        IrState.of(player).setLastActivity(System.currentTimeMillis() / 1000.0);
        inMailbox(() -> functions.run(player, "rew"));
        verifyCommand(new PlayerCommand.Jump(-1, true, false));

        when(playback.count()).thenReturn(0);
        inMailbox(() -> functions.run(player, "fwd_whatever"));
        verify(control, times(2)).execute(any(), any());
    }

    @Test
    void jumpRew_withinFiveSecondsThePreviousSong_elseFromTheStart() {
        when(playback.playingSongElapsed()).thenReturn(3.0);
        inMailbox(() -> functions.run(player, "jump_rew"));
        verifyCommand(new PlayerCommand.Jump(-1, true, false));
        when(playback.playingSongElapsed()).thenReturn(30.0);
        inMailbox(() -> functions.run(player, "jump_rew"));
        verifyCommand(new PlayerCommand.Jump(0, true, false));
    }

    /** Perl: 'zap' — showBriefly ZAPPING_FROM_PLAYLIST with the title first, then playlist zap of the shown entry */
    @Test
    void zap_theShownEntryToZappedSongs_nothingOnAnEmptyQueue() {
        when(nowPlaying.shownIndex(player)).thenReturn(2);
        when(playback.standardTitle(2)).thenReturn("Drag");

        assertThat(run("zap")).isTrue();

        assertThat(brief().line).containsExactly("Moving to Zapped Songs playlist:", "Drag");
        verifyCommand(new PlayerCommand.Zap(2, "Zapped Songs"));

        when(playback.count()).thenReturn(0);
        inMailbox(() -> functions.run(player, "zap"));
        verify(control, times(1)).execute(any(), any());
    }

    @Test
    void songScanner_holdingFwdOrRewOpensIt() {
        assertThat(run("song_scanner")).isTrue();
        verify(songScanner).open(player);
    }

    @Test
    void jumpInSong() {
        inMailbox(() -> functions.run(player, "jumpinsong_fwd"));
        verifyCommand(new PlayerCommand.Seek(1, true));
        inMailbox(() -> functions.run(player, "jumpinsong_rew_10_2"));
        verifyCommand(new PlayerCommand.Seek(-10, true));
    }

    @Test
    void pauseAsksWhetherItIsPaused_nothingOnAnEmptyQueue() {
        inMailbox(() -> functions.run(player, "pause"));
        verifyCommand(new PlayerCommand.Pause(true));
        when(playback.isPaused()).thenReturn(true);
        inMailbox(() -> functions.run(player, "pause"));
        verifyCommand(new PlayerCommand.Pause(false));

        when(playback.count()).thenReturn(0);
        inMailbox(() -> functions.run(player, "pause"));
        verify(control, times(2)).execute(any(), any());
    }

    @Test
    void stopOnAnEmptyQueueShowsTheString() {
        when(playback.count()).thenReturn(0);
        inMailbox(() -> functions.run(player, "stop"));
        assertThat(brief().line).containsExactly("", TEXTS.text("PLAYLIST_EMPTY"));
        verify(control, never()).execute(any(), any());
    }

    @Test
    void stopStops_showsNowPlaying_andTheStringNotToSqueezePlay() {
        inMailbox(() -> functions.run(player, "stop"));
        verifyCommand(new PlayerCommand.Stop());
        assertThat(ScreenStack.of(player).mode()).isEqualTo(NowPlaying.NAME);
        DisplayParts parts = brief();
        assertThat(parts.line).containsExactly("", TEXTS.text("STOPPING"));
        assertThat(parts.popup).isEqualTo(Popup.NONE);
    }

    @Test
    void repeatAndShuffleWithTheIconForSqueezePlay() {
        when(playback.repeat()).thenReturn(2);
        inMailbox(() -> functions.run(player, "repeat_toggle"));
        verifyCommand(new PlayerCommand.SetRepeat(null));
        assertThat(brief().popup).isEqualTo(new Popup.Repeat(PlayerSettings.Repeat.PLAYLIST,
                TEXTS.text("REPEAT_ALL")));

        inMailbox(() -> functions.run(player, "shuffle_on"));
        verifyCommand(new PlayerCommand.SetShuffle(1));
    }

    /** Perl: Slim::Display::Boom::string — the Boom says REPEAT_ONE in its short form, on the display and the popup */
    @Test
    void theBoomSaysRepeatSong() {
        when(playback.repeat()).thenReturn(1);
        inMailbox(() -> functions.run(player, "repeat_toggle"));
        assertThat(brief().popup).isEqualTo(new Popup.Repeat(PlayerSettings.Repeat.SONG, "Repeat Song"));
    }

    @Test
    void powerTogglesFromTheStoredState() {
        inMailbox(() -> functions.run(player, "power_toggle"));
        verifyCommand(new PlayerCommand.SetPower(false, false));
        inMailbox(() -> functions.run(player, "power_on"));
        verifyCommand(new PlayerCommand.SetPower(true, false));
    }

    @Test
    void playdisp_inNowPlayingToThePlayingSong_toggleFromHome_aDigitSetsTheMode() {
        inMailbox(() -> functions.run(player, "playdisp_toggle"));
        assertThat(calls).containsExactly("home playlist");
        assertThat(ScreenStack.of(player).mode()).isEqualTo(NowPlaying.NAME);

        inMailbox(() -> functions.run(player, "playdisp_3"));
        verify(nowPlaying).jump(player, null);
        assertThat(settings.display().playing().current()).isNotEqualTo(3);

        ScreenStack.of(player).pop();
        inMailbox(() -> functions.run(player, "playdisp_3"));
        assertThat(settings.display().playing().current()).isEqualTo(3);
    }

    /** Perl: 'visual' — visual_toggle the next mode (round), visual_n that one; screen 2 follows */
    @Test
    void visualTogglesTheVisualizerMode_aDigitSetsIt() {
        settings = settings.withDisplay(settings.display().withVisualizer(
                new PlayerSettings.Display.Modes(0, List.of(0, 1, 2, 3, 4, 5))));
        inMailbox(() -> functions.run(player, "visual_toggle"));
        assertThat(settings.display().visualizer().current()).isEqualTo(1);
        inMailbox(() -> functions.run(player, "visual_5"));
        assertThat(settings.display().visualizer().current()).isEqualTo(5);
        inMailbox(() -> functions.run(player, "visual_toggle"));
        assertThat(settings.display().visualizer().current()).isZero();
        inMailbox(() -> functions.run(player, "visual_9"));                             // not a mode: stays
        assertThat(settings.display().visualizer().current()).isZero();
    }

    /** Perl: suppressStatus — no "Stopping" while screen 2 of the Transporter shows Now Playing */
    @Test
    void stopShowsNoStringWhileScreen2ShowsNowPlaying() {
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
        ScreenStack.of(player).push(named("settings"));
        inMailbox(() -> functions.run(player, "stop"));
        verifyCommand(new PlayerCommand.Stop());
        verify(display, never()).showBriefly(any(DisplayParts.class), eq(0));
    }

    @Test
    void theMenuFunctionsGoToThePort_laterOnesOnlyLog() {
        inMailbox(() -> functions.run(player, "menu_browse_album"));
        inMailbox(() -> functions.run(player, "home"));
        inMailbox(() -> functions.run(player, "favorites"));
        assertThat(calls).containsExactly("menu menu_browse_album", "menu home", "menu favorites");

        assertThat(run("zap")).isTrue();
        assertThat(calls).hasSize(3);
    }

    @Test
    void thePresetButtonsGoToThePresets() {
        inMailbox(() -> functions.run(player, "playPreset_3"));
        verify(presets).play(player, 3);
        inMailbox(() -> functions.run(player, "playPreset_10"));
        verify(presets).play(player, 10);
        inMailbox(() -> functions.run(player, "preset_release0"));
        verify(presets).hold(player, "release0");
        inMailbox(() -> functions.run(player, "preset_release10"));
        verify(presets).hold(player, "release10");
        inMailbox(() -> functions.run(player, "favorites_add4"));
        verify(presets).save(player, 4);
    }

    @Test
    void favoritesAddKeepsWhatTheScreenHasSelected() {
        // Perl: 'favorites' add — the url, title, type and parser of the mode's item, then FAVORITES_ADDING
        ScreenStack.of(player).push(new Screen() {
            @Override
            public String name() {
                return "INPUT.Choice";
            }

            @Override
            public boolean button(String function) {
                return false;
            }

            @Override
            public Optional<Playable> item() {
                return Optional.of(new Playable("db:album.title=Meds", "Meds", UrlKind.PLAYLIST,
                        Optional.empty(), Optional.empty()));
            }
        });
        when(favorites.add(any())).thenReturn(net.haraldkreuzer.jslimserver.core.favorites.FavoritePath.of(0));
        inMailbox(() -> functions.run(player, "favorites_add"));
        verify(favorites).add(new Playable("db:album.title=Meds", "Meds", UrlKind.PLAYLIST,
                Optional.empty(), Optional.empty()));
    }

    @Test
    void menuPopGoesBack() {
        ScreenStack.of(player).push(named("settings"));
        inMailbox(() -> functions.run(player, "menu_pop"));
        assertThat(ScreenStack.of(player).mode()).isEqualTo("home");
    }

    @Test
    void bassUpByTheIncrement_theMidpointIsSticky() {
        settings = settings.withAudio(settings.audio().withBass(-5));
        inMailbox(() -> functions.run(player, "bass_up"));
        verifyCommand(new PlayerCommand.SetMixer(MixerControl.BASS, 2, true));

        settings = settings.withAudio(settings.audio().withBass(-2));
        inMailbox(() -> functions.run(player, "bass_up"));
        verifyCommand(new PlayerCommand.SetMixer(MixerControl.BASS, 0, false));
        verify(buttons).resetHoldStart(player);
    }

    @Test
    void sleepStepsAndSnoozeRightAfterItSleepsAgain() {
        inMailbox(() -> functions.run(player, "sleep"));
        verifyCommand(new PlayerCommand.Sleep(Duration.ofMinutes(15)));
        assertThat(brief().popup).isEqualTo(Popup.NONE);

        inMailbox(() -> functions.run(player, "snooze"));
        verify(buttons).press(player, "sleep", null, null, true);
    }

    @Test
    void snoozeWhileTheAlarmSounds_elseTheTime() {
        inMailbox(() -> functions.run(player, "snooze"));
        verify(clock).showTimeOrAlarm(player);

        CommonFunctions.SleepMessage.of(player).until = 0;
        AlarmStates.sounding(AlarmState.of(player), "a", false);
        inMailbox(() -> functions.run(player, "snooze"));
        verify(alarmClock).snooze(ID);
    }

    @Test
    void volumemodeOpensForThreeSecondsWithoutPassingTheButton_orCloses() {
        inMailbox(() -> functions.run(player, "volumemode"));
        verify(volumeScreen).open(player, Duration.ofSeconds(3), false);

        inMailbox(() -> functions.run(player, "volume_front"));
        verify(volumeScreen).open(player, Duration.ofSeconds(3));
    }

    @Test
    void titleFormatGoesRound() {
        settings = settings.withDisplay(settings.display().withTitleFormats(
                new PlayerSettings.Display.TitleFormats(List.of(0, 1, 2), 2)));
        inMailbox(() -> functions.run(player, "titleFormat"));
        assertThat(settings.display().titleFormats().current()).isZero();
    }

    @Test
    void brightnessDownWithinTheLevels() {
        int level = settings.display().brightness().powerOn();
        inMailbox(() -> functions.run(player, "brightness_down"));
        assertThat(settings.display().brightness().powerOn()).isEqualTo(Math.max(level - 1, 0));
    }

    @Test
    void randomPlayStartsTheMixThatGoesOnElseATrackMix() {
        // Perl: RandomPlay buttonStart — playRandom($client, $client->pluginData('type') || 'track')
        when(randomMix.active(player.id())).thenReturn(Optional.empty());
        assertThat(run("randomPlay")).isTrue();
        verify(randomMix).start(player.id(), MixType.TRACK, null, null);

        when(randomMix.active(player.id())).thenReturn(Optional.of(MixType.ALBUM));
        inMailbox(() -> functions.run(player, "randomPlay"));
        verify(randomMix).start(player.id(), MixType.ALBUM, null, null);
    }
}
