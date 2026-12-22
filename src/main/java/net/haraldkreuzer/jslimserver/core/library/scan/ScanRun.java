package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.LibraryEvent.ScanDone;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One scan, from the request it works on to its end: the steps it shows (Perl: Slim::Utils::Progress, kept until the
 * next scan starts), whether it is to stop, how it ended, and what holds for its files only (the cover images of their
 * folders, the contributor of the compilations). The scanner publishes the running or the last one; readers take a
 * snapshot. Only the scanner makes and changes it.
 */
public final class ScanRun {

    private static final Duration ALBUMS_EVERY = Duration.ofSeconds(5);

    /** The steps in order; guarded by itself */
    private final List<Step> steps = new ArrayList<>();
    private volatile boolean aborting;
    private volatile Optional<ScanDone.End> end = Optional.empty();
    /** When the albums were made the last time; the scanner's only */
    private long albumsMade = System.nanoTime();
    /** The cover images of the folders, as this scan finds them */
    private final FolderImages images = new FolderImages();
    /**
     * The name of the contributor of the compilations when the scan started: it files them under this name to its
     * end (Perl: the scanner process keeps its variousArtistsObject); a new name renames it after the scan
     */
    private final String variousArtistsName;

    /** It reads the library for the first time or anew; the scanner's only */
    private boolean buildsLibrary;

    ScanRun(String variousArtistsName) {
        this.variousArtistsName = variousArtistsName;
    }

    /** What readers see before the first scan: no steps, no failure; it never runs */
    static ScanRun none() {
        return new ScanRun("");
    }

    /** A new step, running from now; total 0 if not known yet */
    Step step(String name, String folder, long total) {
        Step step = new Step(name, folder, total);
        synchronized (steps) {
            steps.add(step);
        }
        return step;
    }

    /** Perl: abortScan — the run stops after the file it reads */
    void abort() {
        aborting = true;
    }

    boolean aborting() {
        return aborting;
    }

    /**
     * The albums of the tracks read so far are to be made: every few seconds, so clients see them while a long scan
     * runs, and an album that gets tracks all the time (the one of the tracks without one) is not made for each of them
     */
    boolean albumsDue() {
        return System.nanoTime() - albumsMade > ALBUMS_EVERY.toNanos();
    }

    void albumsMade() {
        albumsMade = System.nanoTime();
    }

    /** It builds the library from nothing: what it reads was not added just now */
    void buildLibrary() {
        buildsLibrary = true;
    }

    boolean buildsLibrary() {
        return buildsLibrary;
    }

    FolderImages images() {
        return images;
    }

    String variousArtistsName() {
        return variousArtistsName;
    }

    /** All it was asked to scan is done */
    ScanDone.End completed() {
        return ended(new ScanDone.Completed());
    }

    /** It stopped when it was asked to */
    ScanDone.End aborted() {
        return ended(new ScanDone.Aborted());
    }

    /** The step that runs failed as a whole; every step ends now */
    ScanDone.End failed() {
        String step;
        synchronized (steps) {
            step = steps.stream().filter(s -> s.finish == 0).map(s -> s.name).findFirst().orElse("scanner");
            steps.forEach(Step::finish);
        }
        return ended(new ScanDone.Failed(step));
    }

    private ScanDone.End ended(ScanDone.End how) {
        end = Optional.of(how);
        return how;
    }

    /**
     * What readers see: the steps so far, and why the run did not end as asked ("SCAN_ABORTED" or the name of the
     * step that failed; Perl: the progress row 'failure')
     */
    ScanProgress progress(boolean scanning) {
        Optional<String> failure = end.flatMap(how -> switch (how) {
            case ScanDone.Completed _ -> Optional.empty();
            case ScanDone.Aborted _ -> Optional.of("SCAN_ABORTED");
            case ScanDone.Failed failed -> Optional.of(failed.step());
        });
        synchronized (steps) {
            return new ScanProgress(scanning, steps.stream().map(Step::snapshot).toList(), failure);
        }
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    /** A progress row while it changes; written by the scanner, read by snapshots */
    static final class Step {
        final String name;
        final String folder;
        final long start = now();
        volatile long total;
        volatile long done;
        volatile long finish;
        volatile String info;

        private Step(String name, String folder, long total) {
            this.name = name;
            this.folder = folder;
            this.total = total;
        }

        /** More items than it was started with, once they are known; only the scanner thread counts */
        @SuppressWarnings("NonAtomicOperationOnVolatileField")
        void more(long items) {
            total += items;
        }

        /** What it works on now, e.g. the file */
        void at(String what) {
            info = what;
        }

        /** One more item done; only the scanner thread counts */
        @SuppressWarnings("NonAtomicOperationOnVolatileField")
        void done() {
            done++;
        }

        void finish() {
            if (finish != 0) return;
            if (total == 0) total = done;
            finish = now();
            info = null;
        }

        ScanProgress.Step snapshot() {
            return new ScanProgress.Step(name, Optional.ofNullable(folder), done, total, start, finish,
                    Optional.ofNullable(info));
        }
    }
}
