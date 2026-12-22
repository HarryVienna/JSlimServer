package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.LibraryEvent.ScanDone;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** One scan's progress and end, as readers see them */
class ScanRunTest {

    @Test
    void aNewRun_hasNoStepsAndNoFailure() {
        ScanProgress progress = new ScanRun("Various Artists").progress(true);
        assertThat(progress.scanning()).isTrue();
        assertThat(progress.steps()).isEmpty();
        assertThat(progress.failure()).isEmpty();
    }

    @Test
    void theSteps_inOrder_withWhatTheyCount() {
        ScanRun run = new ScanRun("Various Artists");
        ScanRun.Step first = run.step("directory_new", "/music", 2);
        first.at("/music/a.mp3");
        first.done();
        ScanRun.Step second = run.step("precacheArtwork", null, 0);

        ScanProgress progress = run.progress(true);
        assertThat(progress.steps()).extracting(ScanProgress.Step::name).containsExactly("directory_new",
                "precacheArtwork");
        assertThat(progress.steps().getFirst().percent()).isEqualTo(50);
        assertThat(progress.active().orElseThrow().info()).contains("/music/a.mp3");

        first.finish();
        second.done();
        second.finish();
        progress = run.progress(false);
        assertThat(progress.active()).isEmpty();
        // a step without a total counts what it did
        assertThat(progress.steps().get(1).total()).isEqualTo(1);
    }

    @Test
    void completed_noFailure() {
        ScanRun run = new ScanRun("Various Artists");
        assertThat(run.completed()).isEqualTo(new ScanDone.Completed());
        assertThat(run.progress(false).failure()).isEmpty();
    }

    @Test
    void aborted_saysSo() {
        ScanRun run = new ScanRun("Various Artists");
        run.abort();
        assertThat(run.aborting()).isTrue();
        assertThat(run.aborted()).isEqualTo(new ScanDone.Aborted());
        assertThat(run.progress(false).failure()).contains("SCAN_ABORTED");
    }

    @Test
    void failed_namesTheStepThatRan_andEndsEveryStep() {
        ScanRun run = new ScanRun("Various Artists");
        run.step("discovering_directory", "/music", 0).finish();
        run.step("directory_new", "/music", 3);

        assertThat(run.failed()).isEqualTo(new ScanDone.Failed("directory_new"));
        ScanProgress progress = run.progress(false);
        assertThat(progress.failure()).contains("directory_new");
        assertThat(progress.active()).isEmpty();
    }

    @Test
    void failed_beforeAnyStep_isTheScanner() {
        assertThat(new ScanRun("Various Artists").failed()).isEqualTo(new ScanDone.Failed("scanner"));
    }
}
