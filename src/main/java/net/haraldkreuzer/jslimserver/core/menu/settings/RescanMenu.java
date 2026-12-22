package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.scan.LibraryScanner;
import net.haraldkreuzer.jslimserver.core.library.scan.RescanSchedule;
import net.haraldkreuzer.jslimserver.core.library.ScanType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The rescan settings (Perl: Slim::Plugin::Rescan — setMode and jiveRescanMenu, jiveRescanTypeMenu): when the
 * scheduled rescan runs, whether it is on, its type, and the rescan now — while a scan runs only that it runs; and
 * what a change does. The displays ({@code core.screen.RescanScreens}) and the controllers draw it.
 */
@Component
public class RescanMenu {

    /** An entry of the rescan settings */
    public sealed interface Entry {
        /** the time of the scheduled rescan (Perl: RESCAN_TIMER_SET) */
        record Time(LocalTime time) implements Entry {}

        /** the scheduled rescan on or off (Perl: RESCAN_TIMER_NAME) */
        record Scheduled(boolean on) implements Entry {}

        /** the type of the scheduled rescan, a menu of {@link #types()} (Perl: RESCAN_TIMER_TYPE) */
        record Types() implements Entry {}

        /** rescan now; scanning: a scan runs, nothing to start (Perl: RESCAN_MUSIC_LIBRARY, RESCAN_RESCANNING) */
        record RescanNow(boolean scanning) implements Entry {}
    }

    /** A type of rescan, chosen: the one of the scheduled rescan */
    public record TypeOption(ScanType type, boolean chosen) {}

    private final SettingsStore settings;
    private final LibraryScanner scanner;
    private final RescanSchedule schedule;

    public RescanMenu(SettingsStore settings, LibraryScanner scanner, RescanSchedule schedule) {
        this.settings = settings;
        this.scanner = scanner;
        this.schedule = schedule;
    }

    public List<Entry> entries() {
        LibrarySettings.Rescan rescan = rescan();
        return List.of(new Entry.Time(rescan.time()), new Entry.Scheduled(rescan.scheduled()), new Entry.Types(),
                new Entry.RescanNow(scanner.scanning()));
    }

    /** Perl: the keys of Slim::Music::Import %scanTypes, sorted — the order of {@link ScanType} */
    public List<TypeOption> types() {
        ScanType chosen = rescan().type();
        return Arrays.stream(ScanType.values()).map(type -> new TypeOption(type, type == chosen)).toList();
    }

    /** The time of the scheduled rescan */
    public void setTime(LocalTime time) {
        update(rescan -> rescan.withTime(time));
    }

    /** The scheduled rescan on or off */
    public void setScheduled(boolean on) {
        update(rescan -> rescan.withScheduled(on));
    }

    /** The type of the scheduled rescan */
    public void chooseType(ScanType type) {
        update(rescan -> rescan.withType(type));
    }

    /** Perl: executeRescan — the scan of the chosen type now; nothing while a scan runs */
    public void rescanNow() {
        schedule.rescanNow();
    }

    private LibrarySettings.Rescan rescan() {
        return settings.get(LibrarySettings.AREA).rescan();
    }

    private void update(UnaryOperator<LibrarySettings.Rescan> change) {
        settings.update(LibrarySettings.AREA, s -> s.withRescan(change.apply(s.rescan())));
    }
}
