package net.haraldkreuzer.jslimserver.core.library.scan;

import java.util.List;
import java.util.Optional;

/**
 * How far a scan is (Perl: Slim::Utils::Progress, the rows of type 'importer' in the table progress): its steps in
 * order, and why the last scan failed.
 *
 * @param scanning a scan runs
 * @param steps    the steps of the running scan, or of the last one (Perl keeps them until the next scan)
 * @param failure  why the last scan did not end: "SCAN_ABORTED", or the name of the step that failed; empty if it
 *                 ended (Perl: the progress row 'failure')
 */
public record ScanProgress(boolean scanning, List<Step> steps, Optional<String> failure) {

    public ScanProgress {
        steps = List.copyOf(steps);
    }

    /**
     * One step (Perl: a progress row).
     *
     * @param name   the step, e.g. "directory_new"; its string is NAME_PROGRESS (Perl: the name after the "|")
     * @param folder the folder it works on, e.g. the music folder; empty for a step of the whole library (Perl: the
     *               part before the "|")
     * @param done   items done
     * @param total  items in all, 0 if not known yet
     * @param start  epoch seconds
     * @param finish epoch seconds, 0 while it runs
     * @param info   what it works on now, e.g. the file
     */
    public record Step(String name, Optional<String> folder, long done, long total, long start, long finish,
                       Optional<String> info) {

        /** Perl: $p->active */
        public boolean active() {
            return finish == 0;
        }

        /** Perl: rescanprogressQuery — 100 when finished, else done/total, -1 without a total */
        public int percent() {
            return finish != 0 ? 100 : total > 0 ? (int) (done * 100 / total) : -1;
        }
    }

    /** Perl: the active progress row of serverstatus */
    public Optional<Step> active() {
        return steps.stream().filter(Step::active).findFirst();
    }
}
