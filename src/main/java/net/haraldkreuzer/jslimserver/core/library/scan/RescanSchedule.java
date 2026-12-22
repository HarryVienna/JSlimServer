package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.ScanRequest;

import net.haraldkreuzer.jslimserver.core.library.ScanType;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The daily rescan and the rescan asked for now (Perl: Slim::Plugin::Rescan — setTimer, checkScanTimer,
 * executeRescan; a part of the core here).
 * <p>
 * Perl checks every minute whether the minute of the day is the one of the pref; here the next run is planned at that
 * minute, and planned anew when the settings change. Unlike Perl: Perl never runs at 0:00 ({@code if ($scantime && …)},
 * 0 is false) — here midnight is a time like any other.
 */
@Component
public class RescanSchedule {

    private static final Logger LOGGER = LoggerFactory.getLogger(RescanSchedule.class);

    private final SettingsStore settings;
    private final LibraryScanner scanner;
    /** The timer of the daily rescan: a thread of its own, it only starts the scan (which runs on its own thread) */
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("rescan-schedule").factory());
    private final AtomicReference<ScheduledFuture<?>> next = new AtomicReference<>();

    public RescanSchedule(SettingsStore settings, LibraryScanner scanner) {
        this.settings = settings;
        this.scanner = scanner;
    }

    /** Perl: initPlugin — setTimer */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        plan();
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    /**
     * A change of the time, the schedule or the type plans anew. A change of how tags become entries empties the
     * library and scans it anew (Perl: Slim::Utils::Prefs init — setChange wipecache on splitList, groupdiscs,
     * useTPE2AsAlbumArtist, ignoredarticles); queued while a scan runs.
     */
    @EventListener
    public void onSettings(SettingsChanged.Global<LibrarySettings> change) {
        if (!change.before().rescan().equals(change.after().rescan())) plan();
        if (!entriesOf(change.before().library()).equals(entriesOf(change.after().library()))) {
            LOGGER.info("Library settings changed, wiping the library and scanning it anew");
            scanner.scan(new ScanRequest.Everything());
        }
    }

    /** What makes the entries of the library out of the tags */
    private static List<Object> entriesOf(LibrarySettings.Library library) {
        return List.of(library.splitList(), library.groupDiscs(), library.tpe2AsAlbumArtist(), library.ignoredArticles());
    }

    /**
     * Perl: executeRescan (the command, PLAY on "Press PLAY to rescan", the timer) — the scan of the chosen
     * type, unless one runs
     *
     * @return the scan was asked for
     */
    public boolean rescanNow() {
        if (scanner.scanning()) return false;
        ScanType type = rescan().type();
        LOGGER.info("Initiating scan of type: {}", type);
        scanner.scan(type.request());
        return true;
    }

    /** The next run, or empty without a schedule */
    private void plan() {
        LibrarySettings.Rescan rescan = rescan();
        ScheduledFuture<?> planned = null;
        if (rescan.scheduled()) {
            ZonedDateTime now = ZonedDateTime.now();
            Duration delay = Duration.between(now, nextRun(now, rescan.time()));
            planned = scheduler.schedule(this::due, delay.toMillis(), TimeUnit.MILLISECONDS);
            LOGGER.debug("Next scheduled rescan in {}", delay);
        }
        ScheduledFuture<?> before = next.getAndSet(planned);
        if (before != null) before.cancel(false);
    }

    private LibrarySettings.Rescan rescan() {
        return settings.get(LibrarySettings.AREA).rescan();
    }

    private void due() {
        try {
            rescanNow();
        } finally {
            plan();
        }
    }

    /** The next time of day after now (to the minute; now itself counts as passed) */
    static ZonedDateTime nextRun(ZonedDateTime now, LocalTime time) {
        ZonedDateTime run = now.with(time.truncatedTo(ChronoUnit.MINUTES));
        return run.isAfter(now) ? run : run.plusDays(1).with(time.truncatedTo(ChronoUnit.MINUTES));
    }
}
