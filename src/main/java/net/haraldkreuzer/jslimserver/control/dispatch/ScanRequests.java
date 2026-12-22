package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.menu.settings.RescanMenu;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.scan.LibraryScanner;
import net.haraldkreuzer.jslimserver.core.library.scan.ScanProgress;
import net.haraldkreuzer.jslimserver.core.library.ScanRequest;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The LMS forms of scanning the library (Perl: Slim::Control::Commands rescanCommand, wipecacheCommand,
 * abortScanCommand; Queries rescanQuery, rescanprogressQuery, the progress of serverstatusQuery). The scan is the
 * core's (core.library.scan.LibraryScanner).
 */
@Component
public class ScanRequests implements CommandRegistrar {

    private final LibraryScanner scanner;
    private final LibraryFolders libraryFolders;
    private final Translations translations;
    private final RescanMenu rescanMenu;

    public ScanRequests(LibraryScanner scanner, LibraryFolders libraryFolders, Translations translations,
                        RescanMenu rescanMenu) {
        this.scanner = scanner;
        this.rescanMenu = rescanMenu;
        this.libraryFolders = libraryFolders;
        this.translations = translations;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("rescan", "?"), 0, 1, 0, this::isScanning);
        registry.addDispatch(List.of("rescan", "_mode", "_singledir"), 0, 0, 0, this::rescan);
        registry.addDispatch(List.of("wipecache", "_queue"), 0, 0, 0, this::wipecache);
        registry.addDispatch(List.of("abortscan"), 0, 0, 0, this::abortscan);
        registry.addDispatch(List.of("rescanschedule", "run"), 0, 0, 0, this::rescanNow);
        registry.addDispatch(List.of("rescanprogress"), 0, 1, 1, this::rescanprogress);
    }

    /**
     * ['rescan', _mode, _singledir] — rescan [full|playlists] [folder]. A folder outside the music folders is not
     * scanned, a folder is scanned without the playlist folder (the core's LibraryScanner decides). Perl first ignores
     * a folder disabled for all media types; there are none (only music: no folder options per media type). Only the
     * local music is scanned: no scan by an external process, no importers of plugins (Perl: modes 'external',
     * 'onlinelibrary').
     */
    public void rescan(Request request) {
        String mode = PerlUtils.isTrue(request.getParam("_mode")) ? request.getParam("_mode") : "full";
        String singledir = request.getParam("_singledir");
        Optional<Path> folder = PerlUtils.isTrue(singledir)
                ? Optional.of(FileUrls.pathFromFileURL(singledir)) : Optional.empty();
        if (!libraryFolders.mediaDirs().isEmpty()) {
            scanner.scan(mode.equals("playlists") ? new ScanRequest.Playlists() : new ScanRequest.Changes(folder));
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** ['wipecache', _queue] — the library emptied and scanned anew; queued while a scan runs */
    public void wipecache(Request request) {
        scanner.scan(new ScanRequest.Everything());
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['rescanschedule', 'run'] — the scan of the chosen type now (Perl: Slim::Plugin::Rescan executeRescan,
     * ['rescanplugin', 'rescan']). The names of the scheduled rescan are the core's: only its own menus send them.
     */
    public void rescanNow(Request request) {
        rescanMenu.rescanNow();
        request.setStatus(RequestStatus.DONE);
    }

    /** ['abortscan'] */
    public void abortscan(Request request) {
        scanner.abort();
        request.setStatus(RequestStatus.DONE);
    }

    /** ['rescan', '?'] — 1 while a scan is running */
    public void isScanning(Request request) {
        request.addResult("_rescan", scanner.scanning() ? 1 : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['rescanprogress'] — while scanning: per step its percentage, the steps, the total time, the step's long name
     * with its folder and what the active one works on; else rescan 0 and why the last scan failed
     */
    public void rescanprogress(Request request) {
        ScanProgress progress = scanner.progress();
        if (progress.scanning()) {
            request.addResult("rescan", 1);
            long totalTime = 0;
            List<String> names = new ArrayList<>();
            long now = System.currentTimeMillis() / 1000;
            for (ScanProgress.Step step : progress.steps()) {
                step.folder().ifPresent(folder -> request.addResult("fullname",
                        string(step.name()) + translations.text("COLON") + " " + folder));
                request.addResult(step.name(), step.percent());
                names.add(step.name());
                totalTime += (step.finish() != 0 ? step.finish() : now) - step.start();
                if (step.active()) step.info().ifPresent(info -> request.addResult("info", info));
            }
            if (!names.isEmpty()) request.addResult("steps", String.join(",", names));
            request.addResult("totaltime", String.format(Locale.ROOT, "%02d:%02d:%02d", totalTime / 3600,
                    totalTime % 3600 / 60, totalTime % 60));
        } else {
            request.addResult("rescan", 0);
            progress.failure().ifPresent(failure -> request.addResult("lastscanfailed", failed(failure)));
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: serverstatusQuery — rescan and the active step while scanning, else lastscan */
    public void serverStatus(Request request) {
        ScanProgress progress = scanner.progress();
        if (progress.scanning()) {
            request.addResult("rescan", "1");
            progress.active().ifPresent(step -> {
                request.addResult("progressname", string(step.name()));
                request.addResult("progressdone", step.done());
                request.addResult("progresstotal", step.total());
            });
        } else {
            // Perl: lastScanTime — the value of the metainformation row (a string), 0 without one
            long last = scanner.lastScanTime();
            request.addResult("lastscan", last == 0 ? (Object) 0 : String.valueOf(last));
        }
    }

    /** Perl: $request->string(NAME_PROGRESS) */
    private String string(String step) {
        return translations.text(step.toUpperCase(Locale.ROOT) + "_PROGRESS");
    }

    /** Perl: _scanFailed */
    private String failed(String failure) {
        if (failure.equals("SCAN_ABORTED")) return translations.text(failure);
        return translations.text("FAILURE_PROGRESS", string(failure));
    }
}
