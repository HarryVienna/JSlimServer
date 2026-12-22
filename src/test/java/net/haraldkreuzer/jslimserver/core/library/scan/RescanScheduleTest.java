package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.ScanType;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The scheduled rescan (Perl: Slim::Plugin::Rescan checkScanTimer, executeRescan). When the next run is, is
 * {@link RescanSchedule#nextRun}; that it is planned on the timer is not tested (no clock and no timer injected only
 * for a test).
 */
class RescanScheduleTest {

    private static final ZoneId VIENNA = ZoneId.of("Europe/Vienna");

    private final SettingsStore settings = mock(SettingsStore.class);
    private final LibraryScanner scanner = mock(LibraryScanner.class);
    private RescanSchedule schedule;

    private RescanSchedule schedule(LibrarySettings.Rescan rescan) {
        when(settings.get(LibrarySettings.AREA)).thenReturn(LibrarySettings.DEFAULTS.withRescan(rescan));
        schedule = new RescanSchedule(settings, scanner);
        return schedule;
    }

    @AfterEach
    void stopTimer() {
        if (schedule != null) schedule.stop();
    }

    @Test
    void theNextRun_todayOrTomorrow_toTheMinute() {
        ZonedDateTime morning = ZonedDateTime.of(2026, 11, 11, 8, 30, 15, 0, VIENNA);
        assertThat(RescanSchedule.nextRun(morning, LocalTime.of(9, 0)))
                .isEqualTo(ZonedDateTime.of(2026, 11, 11, 9, 0, 0, 0, VIENNA));
        // the minute itself has passed: tomorrow
        ZonedDateTime nine = ZonedDateTime.of(2026, 11, 11, 9, 0, 0, 0, VIENNA);
        assertThat(RescanSchedule.nextRun(nine, LocalTime.of(9, 0)))
                .isEqualTo(ZonedDateTime.of(2026, 11, 12, 9, 0, 0, 0, VIENNA));
        // midnight is a time like any other (Unlike Perl: Perl never runs at 0:00)
        assertThat(RescanSchedule.nextRun(morning, LocalTime.MIDNIGHT))
                .isEqualTo(ZonedDateTime.of(2026, 11, 12, 0, 0, 0, 0, VIENNA));
    }

    @Test
    void rescanNow_theChosenType_unlessAScanRuns() {
        RescanSchedule wipe = schedule(new LibrarySettings.Rescan(LocalTime.of(9, 0), true, ScanType.EVERYTHING));
        assertThat(wipe.rescanNow()).isTrue();
        verify(scanner).scan(new ScanRequest.Everything());

        when(scanner.scanning()).thenReturn(true);
        assertThat(wipe.rescanNow()).isFalse();

        assertThat(ScanType.PLAYLISTS.request()).isEqualTo(new ScanRequest.Playlists());
        assertThat(ScanType.CHANGES.request()).isEqualTo(ScanRequest.Changes.all());
    }

    @Test
    void howTagsBecomeEntries_changed_wipesAndScansAnew_otherSettingsDoNot() {
        LibrarySettings.Rescan off = new LibrarySettings.Rescan(LocalTime.of(9, 0), false, ScanType.CHANGES);
        RescanSchedule schedule = schedule(off);
        LibrarySettings before = LibrarySettings.DEFAULTS.withRescan(off);

        schedule.onSettings(new SettingsChanged.Global<>(LibrarySettings.AREA, before,
                before.withLibrary(before.library().withPrecacheArtwork(false))));
        verify(scanner, never()).scan(any());

        schedule.onSettings(new SettingsChanged.Global<>(LibrarySettings.AREA, before,
                before.withLibrary(before.library().withSplitList("; /"))));
        schedule.onSettings(new SettingsChanged.Global<>(LibrarySettings.AREA, before,
                before.withLibrary(before.library().withGroupDiscs(false))));
        verify(scanner, times(2)).scan(new ScanRequest.Everything());
    }
}
