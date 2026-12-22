package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.randommix.MixType;
import net.haraldkreuzer.jslimserver.core.randommix.RandomMix;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.SequencedMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Random Mix on a player's display (Perl: Slim::Plugin::RandomPlay::Plugin setMode) with the core's widgets */
class RandomMixMenuTest {

    private static final PlayerId ID = PlayerId.of("00:04:20:05:00:02");

    private final RandomMix randomMix = mock(RandomMix.class);
    private final Player player;
    private final RandomMixMenu menu;

    RandomMixMenuTest() {
        PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
        when(settingsService.get(PlayerSettings.AREA, ID)).thenReturn(PlayerSettings.defaults(DeviceProfile.CLIENT));
        SettingsStore store = mock(SettingsStore.class);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        Widgets widgets = new Widgets(mock(Buttons.class), settingsService,
                mock(PlayerMailboxes.class), store, TestTexts.TRANSLATIONS, TestTexts.DATE_FORMATS);
        when(randomMix.active(ID)).thenReturn(Optional.empty());
        menu = new RandomMixMenu(widgets, randomMix, TestTexts.TRANSLATIONS);

        player = new Players().connect(ID, TestDevice.silent(), DeviceProfile.CLIENT, "0");
        Display display = mock(Display.class);
        TestDisplays.attach(player, display);
        when(display.symbols(anyString())).thenReturn(">");
        when(display.displayWidth()).thenReturn(320);
        when(display.measureText(anyString(), anyInt())).thenReturn(10);
        ScreenStack.of(player).push(Screen.NONE);
        ScreenStack.of(player).push(menu.screen(player));
    }

    @SuppressWarnings("unchecked")
    private <T> ChoiceList<T> list() {
        return (ChoiceList<T>) ScreenStack.of(player).top().orElseThrow();
    }

    private void select(int index) {
        ChoiceList<Object> list = list();
        while (list.index() != index) list.button("down");
    }

    @Test
    void theMixesInPerlsOrder_thenTheGenreFilter() {
        assertThat(list().items()).containsExactly(new RandomMixMenu.Entry.Mix(MixType.TRACK),
                new RandomMixMenu.Entry.Mix(MixType.ALBUM), new RandomMixMenu.Entry.Mix(MixType.CONTRIBUTOR),
                new RandomMixMenu.Entry.Mix(MixType.YEAR), new RandomMixMenu.Entry.GenreFilter());
    }

    @Test
    void playStartsAMix_addAddsOne_andTheListGainsTheEntryThatEndsIt() {
        select(1);
        when(randomMix.active(ID)).thenReturn(Optional.of(MixType.ALBUM));
        list().button("play");
        verify(randomMix).start(ID, MixType.ALBUM, null, null);
        assertThat(list().items()).last().isEqualTo(new RandomMixMenu.Entry.Disable());

        select(0);
        list().button("add");
        verify(randomMix).add(ID, MixType.TRACK);
    }

    @Test
    void rightOnDisableEndsTheMix() {
        when(randomMix.active(ID)).thenReturn(Optional.of(MixType.TRACK));
        list().button("play");   // the list gains its disable entry
        select(5);
        when(randomMix.active(ID)).thenReturn(Optional.empty());
        list().button("exit_right");
        verify(randomMix).stop(ID);
        assertThat(list().items()).hasSize(5);
    }

    @Test
    void opensAgainAtTheEntryChosenLast_theMixesAndTheGenres() {
        SequencedMap<String, Boolean> genres = new LinkedHashMap<>();
        genres.put("Jazz", true);
        genres.put("Rock", false);
        when(randomMix.genres()).thenReturn(genres);
        select(2);
        ScreenStack.of(player).push(menu.screen(player));
        assertThat(list().index()).isEqualTo(2);

        select(4);
        list().button("exit_right");
        select(2);
        list().button("exit_left");
        list().button("exit_right");
        ChoiceList<RandomMixMenu.GenreEntry> filter = list();
        assertThat(filter.selected()).isEqualTo(new RandomMixMenu.GenreEntry.Genre("Rock"));
    }

    @Test
    void theGenreFilter_rightSwitchesAGenre_selectAllSwitchesAll() {
        SequencedMap<String, Boolean> genres = new LinkedHashMap<>();
        genres.put("Jazz", true);
        genres.put("Rock", false);
        when(randomMix.genres()).thenReturn(genres);
        select(4);
        list().button("exit_right");
        assertThat(list().items()).containsExactly(new RandomMixMenu.GenreEntry.SelectAll(),
                new RandomMixMenu.GenreEntry.Genre("Jazz"), new RandomMixMenu.GenreEntry.Genre("Rock"));

        // Perl: toggleGenreState — select all is not ticked (Rock is out), so right takes every genre in
        list().button("exit_right");
        verify(randomMix).chooseAllGenres(true);
        select(2);
        list().button("exit_right");
        verify(randomMix).chooseGenre("Rock", true);
        select(1);
        list().button("exit_right");
        verify(randomMix).chooseGenre("Jazz", false);
    }
}
