package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmState;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmStates;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.MediaUrls;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.TitleFormatter;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.PlayerTitles;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The alarm on the display (Perl: Slim::Utils::Alarm sound, snooze, stopSnooze, stop) */
class AlarmScreensTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");

    private final Players players = new Players();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final ScreenSavers screenSavers = mock(ScreenSavers.class);
    private final TrackRepository tracks = mock(TrackRepository.class);
    private final LibraryCatalog catalog = mock(LibraryCatalog.class);
    private final AlarmSounds sounds = mock(AlarmSounds.class);
    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
    private final AlarmScreens screens;
    private final Player player;

    AlarmScreensTest() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        screens = new AlarmScreens(players, settings, mailboxes, screenSavers, catalog,
                new PlayerTitles(settings, TestTexts.DEFAULT_SETTINGS, new TitleFormatter(tracks, TestTexts.TRANSLATIONS,
                        TestTexts.DATE_FORMATS, TestProtocols.HANDLERS), catalog),
                TestTexts.TRANSLATIONS,
                new MediaUrls(TestProtocols.HANDLERS), sounds);
        player = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(10, 60, ID, ""), "60");
        TestDisplays.attach(player, display);
        ScreenStack.of(player).push(Screen.NONE);
        when(settings.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(player.profile()));
        AlarmSettings.Alarm alarm = AlarmSettings.Alarm.newDaily("a", LocalTime.of(7, 0), Instant.now())
                .withPlaylist(Optional.of("file:///list.m3u"));
        when(settings.get(AlarmSettings.AREA, ID)).thenReturn(AlarmSettings.DEFAULTS.save(alarm));
        AlarmStates.sounding(AlarmState.of(player), "a", false);
    }

    private DisplayParts brief(int ms) {
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(ms));
        return parts.getValue();
    }

    @Test
    void soundingShowsTheSaver_thenWhatPlaysForThirtySeconds() {
        Track playlist = mock(Track.class);
        when(playlist.getTitle()).thenReturn("Morning");
        when(catalog.trackByUrl("file:///list.m3u")).thenReturn(Optional.of(playlist));
        screens.on(new PlayerEvent.AlarmSounded(ID, "a"));
        verify(screenSavers).showAlarmSaver(player);
        verify(display, never()).showBriefly(any(DisplayParts.class), anyInt());

        timers.getFirst().run();
        DisplayParts parts = brief(30_000);
        assertThat(parts.line).containsExactly(TEXTS.text("ALARM_NOW_PLAYING"), "Morning");
        assertThat(parts.popup).isEqualTo(Popup.NONE);
    }

    /** Perl: the name the sound was registered with ($alarmPlaylists) comes before the title of the url */
    @Test
    void theNameOfTheAlarmSoundComesFirst() {
        when(sounds.find("file:///list.m3u")).thenReturn(Optional.of(
                new AlarmSounds.Sound("Natural sounds", Optional.of("file:///list.m3u"), Optional.empty())));
        screens.on(new PlayerEvent.AlarmSounded(ID, "a"));
        timers.getFirst().run();
        assertThat(brief(30_000).line).containsExactly(TEXTS.text("ALARM_NOW_PLAYING"), "Natural sounds");
    }

    /** Unlike Perl: stopped or snoozed before the delay, no message covers theirs */
    @Test
    void noMessageIfTheAlarmWasStoppedOrSnoozedMeanwhile() {
        screens.on(new PlayerEvent.AlarmSounded(ID, "a"));
        AlarmStates.sounding(AlarmState.of(player), "a", true);
        timers.getFirst().run();
        AlarmStates.sounding(AlarmState.of(player), null, false);
        timers.getFirst().run();
        verify(display, never()).showBriefly(any(DisplayParts.class), anyInt());
    }

    @Test
    void withTheAlarmSaverShownTheMessageIsShort() {
        ScreenStack.of(player).push(new Screen() {
            @Override
            public String name() {
                return PlayerSettings.defaults(player.profile()).screenSavers().alarm();
            }

            @Override
            public boolean button(String function) {
                return false;
            }
        });
        screens.on(new PlayerEvent.AlarmSounded(ID, "a"));
        timers.getFirst().run();
        brief(3_000);
    }

    @Test
    void snoozeAndItsEnd() {
        screens.on(new PlayerEvent.AlarmSnoozed(ID, "a"));
        assertThat(brief(3_000).line).containsExactly(TEXTS.text("ALARM_SNOOZE"));
        verify(screenSavers).showAlarmSaver(player);
    }

    @Test
    void stopTakesTheSaverDown() {
        screens.on(new PlayerEvent.AlarmEnded(ID, "a"));
        verify(screenSavers).hideAlarmSaver(player);
        assertThat(brief(3_000).line).containsExactly(TEXTS.text("ALARM_STOPPED"));
    }
}
