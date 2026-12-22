package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.scan.LibraryScanner;
import net.haraldkreuzer.jslimserver.core.library.scan.RescanSchedule;
import net.haraldkreuzer.jslimserver.core.library.ScanType;
import net.haraldkreuzer.jslimserver.core.menu.settings.RescanMenu.Entry;
import net.haraldkreuzer.jslimserver.core.menu.settings.RescanMenu.TypeOption;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalTime;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The rescan settings of a controller (Perl: Slim::Plugin::Rescan jiveRescanMenu, jiveRescanTypeMenu) */
class RescanMenuTest {

    private final SettingsStore settings = mock(SettingsStore.class);
    private final LibraryScanner scanner = mock(LibraryScanner.class);
    private final RescanSchedule schedule = mock(RescanSchedule.class);
    private final RescanMenu menu = new RescanMenu(settings, scanner, schedule);
    private final LibrarySettings set = LibrarySettings.DEFAULTS.withRescan(
            new LibrarySettings.Rescan(LocalTime.of(3, 30), true, ScanType.PLAYLISTS));

    @BeforeEach
    void setUp() {
        when(settings.get(LibrarySettings.AREA)).thenReturn(set);
    }

    /** the settings after the change the menu made */
    @SuppressWarnings("unchecked")
    private LibrarySettings.Rescan changed() {
        ArgumentCaptor<UnaryOperator<LibrarySettings>> change = ArgumentCaptor.forClass(UnaryOperator.class);
        verify(settings).update(eq(LibrarySettings.AREA), change.capture());
        return change.getValue().apply(set).rescan();
    }

    @Test
    void theTimeTheScheduleTheTypeAndTheRescanNow() {
        assertThat(menu.entries()).containsExactly(new Entry.Time(LocalTime.of(3, 30)), new Entry.Scheduled(true),
                new Entry.Types(), new Entry.RescanNow(false));
    }

    @Test
    void whileAScanRuns_nothingToStart() {
        when(scanner.scanning()).thenReturn(true);
        assertThat(menu.entries()).last().isEqualTo(new Entry.RescanNow(true));
    }

    /** Perl: the keys of Slim::Music::Import %scanTypes, sorted (1rescan, 2wipedb, 3playlist) */
    @Test
    void theTypesInTheirOrder_theChosenMarked() {
        assertThat(menu.types()).containsExactly(new TypeOption(ScanType.CHANGES, false),
                new TypeOption(ScanType.EVERYTHING, false), new TypeOption(ScanType.PLAYLISTS, true));
    }

    @Test
    void theChangesGoToTheSettings() {
        menu.setTime(LocalTime.of(4, 15));
        assertThat(changed()).isEqualTo(new LibrarySettings.Rescan(LocalTime.of(4, 15), true, ScanType.PLAYLISTS));
    }

    @Test
    void theScheduleOnOrOff() {
        menu.setScheduled(false);
        assertThat(changed().scheduled()).isFalse();
    }

    @Test
    void aTypeChosen() {
        menu.chooseType(ScanType.EVERYTHING);
        assertThat(changed().type()).isEqualTo(ScanType.EVERYTHING);
    }

    @Test
    void rescanNow_theScanOfTheChosenType() {
        menu.rescanNow();
        verify(schedule).rescanNow();
    }
}
