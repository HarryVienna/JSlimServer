package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import java.util.Optional;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The alarm clock menus (Perl: Slim::Buttons::Alarm) with the core's widgets */
class AlarmMenuTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:01");

    private final PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
    private final AlarmSounds sounds = mock(AlarmSounds.class);
    private final Display display = mock(Display.class);
    private final List<Runnable> timers = new ArrayList<>();
    private final AlarmMenu menu;
    private final Player player;
    private AlarmSettings alarms = AlarmSettings.DEFAULTS;

    @SuppressWarnings("unchecked")
    AlarmMenuTest() {
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        when(settingsService.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        when(settingsService.get(AlarmSettings.AREA, ID)).thenAnswer(call -> alarms);
        when(settingsService.update(eq(AlarmSettings.AREA), eq(ID), any())).thenAnswer(call -> {
            alarms = ((UnaryOperator<AlarmSettings>) call.getArgument(2)).apply(alarms);
            return alarms;
        });
        when(sounds.all()).thenReturn(List.of(
                new AlarmSounds.Kind("Current Playlist", List.of(new AlarmSounds.Sound("Use current", Optional.empty(), Optional.empty())), true),
                new AlarmSounds.Kind("Playlists", List.of(new AlarmSounds.Sound("Morning", Optional.of("file:///m.m3u"), Optional.of("html/images/playlists.png"))), false)));
        Widgets widgets = new Widgets(mock(Buttons.class), settingsService, mailboxes, store, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        menu = new AlarmMenu(widgets, settingsService, sounds, TestTexts.TRANSLATIONS, TestTexts.ALARM_TEXTS);

        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        TestDisplays.attach(player, display);
        when(display.symbols(anyString())).thenReturn(">");
        when(display.displayWidth()).thenReturn(320);
        when(display.measureText(anyString(), anyInt())).thenReturn(10);
        ScreenStack.of(player).push(Screen.NONE);
        ScreenStack.of(player).push(menu.screen(player));
    }

    @SuppressWarnings("unchecked")
    private ChoiceList<AlarmMenu.Entry> list() {
        return (ChoiceList<AlarmMenu.Entry>) ScreenStack.of(player).top().orElseThrow();
    }

    private List<String> labels() {
        return list().items().stream().map(AlarmMenu.Entry::label).toList();
    }

    /** Select the entry with that label and go right into it */
    private void open(String label) {
        ChoiceList<AlarmMenu.Entry> list = list();
        while (!list.selected().label().equals(label)) list.button("down");
        list.button("exit_right");
    }

    private void addAlarmAtSeven() {
        open(TEXTS.text("ALARM_ADD"));
        open(TEXTS.text("ALARM_SET_TIME"));
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Time");
        for (int i = 0; i < 5; i++) ScreenStack.of(player).top().orElseThrow().button("down");
        ScreenStack.of(player).top().orElseThrow().button("exit_right");
    }

    @Test
    void withoutAlarms_addVolumeAndAllAlarmsAtTheBottom() {
        assertThat(labels()).containsExactly(TEXTS.text("ALARM_ADD"), TEXTS.text("ALARM_VOLUME"),
                TEXTS.text("ALARM_ALL_ALARMS"));
    }

    @Test
    void addingAnAlarm_theTimeComesFirst_settingItSavesTheEnabledAlarm() {
        open(TEXTS.text("ALARM_ADD"));
        assertThat(labels().getFirst()).isEqualTo(TEXTS.text("ALARM_SET_TIME"));
        assertThat(labels().getLast()).isEqualTo(TEXTS.text("ALARM_ALARM"));

        // nothing is saved before the time is set
        open(TEXTS.text("ALARM_ALARM_REPEAT"));
        assertThat(alarms.daily()).isEmpty();

        ScreenStack.of(player).goBack();
        addAlarmAtSeven();
        assertThat(alarms.daily()).singleElement().satisfies(alarm -> {
            assertThat(alarm.time()).isEqualTo(LocalTime.of(7, 0));
            assertThat(alarm.enabled()).isTrue();
        });
        ScreenStack.of(player).goBack();
        assertThat(labels().getFirst()).isEqualTo(TEXTS.text("ALARM_ALL_ALARMS"));
        assertThat(labels().get(1)).startsWith(TEXTS.text("ALARM_ALARM") + " 1 (");
    }

    @Test
    void theDaysOfAnAlarm() {
        alarms = alarms.save(AlarmSettings.Alarm.newDaily("a", LocalTime.of(6, 30), Instant.now()).withEnabled(true));
        ScreenStack.of(player).goBack();
        ScreenStack.of(player).push(menu.screen(player));
        open(TEXTS.text("ALARM_ALARM") + " 1 (" + TestTexts.ALARM_TEXTS.displayStr(alarms.daily().getFirst()) + ")");
        open(TEXTS.text("ALARM_SET_DAYS"));
        open(TEXTS.text("ALARM_DAY0"));
        assertThat(alarms.daily().getFirst().days()).doesNotContain(DayOfWeek.SUNDAY).hasSize(6);
        open(TEXTS.text("ALARM_EVERY_DAY"));
        assertThat(alarms.daily().getFirst().days()).hasSize(7);
    }

    @Test
    void theSoundsWithTheCurrentPlaylistAtTheTop() {
        alarms = alarms.save(AlarmSettings.Alarm.newDaily("a", LocalTime.of(6, 30), Instant.now()));
        ScreenStack.of(player).goBack();
        ScreenStack.of(player).push(menu.screen(player));
        open(labels().get(1));
        open(TEXTS.text("ALARM_SELECT_PLAYLIST"));
        assertThat(labels()).containsExactly("Use current", "Playlists");
        open("Playlists");
        open("Morning");
        assertThat(alarms.daily().getFirst().playlist()).hasValue("file:///m.m3u");
        // the title and picture of the sound are kept with the alarm
        assertThat(alarms.daily().getFirst().title()).hasValue("Morning");
        assertThat(alarms.daily().getFirst().image()).hasValue("html/images/playlists.png");
    }

    @Test
    void deletingGoesBackToTheTopAfterTheMessage() {
        alarms = alarms.save(AlarmSettings.Alarm.newDaily("a", LocalTime.of(6, 30), Instant.now()));
        ScreenStack.of(player).goBack();
        ScreenStack.of(player).push(menu.screen(player));
        open(labels().get(1));
        open(TEXTS.text("ALARM_DELETE"));
        open(TEXTS.text("ALARM_DELETE"));
        assertThat(alarms.daily()).isEmpty();
        // Perl: the callback of the message goes back, when it ends (not on a timer of its own)
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(any(Lines.class), brief.capture());
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Choice");
        assertThat(labels()).doesNotContain(TEXTS.text("ALARM_ADD"));
        brief.getValue().done().run();
        assertThat(labels()).containsExactly(TEXTS.text("ALARM_ADD"), TEXTS.text("ALARM_VOLUME"),
                TEXTS.text("ALARM_ALL_ALARMS"));
    }

    @Test
    void theAlarmVolumeChangesByTheStep() {
        open(TEXTS.text("ALARM_VOLUME"));
        assertThat(ScreenStack.of(player).mode()).isEqualTo("INPUT.Bar");
        ScreenStack.of(player).top().orElseThrow().button("up");
        assertThat(alarms.defaultVolume()).isEqualTo(AlarmSettings.DEFAULTS.defaultVolume() + 1);
    }

    @Test
    void allAlarmsOnAndOff() {
        open(TEXTS.text("ALARM_ALL_ALARMS"));
        assertThat(alarms.enabled()).isFalse();
    }
}
