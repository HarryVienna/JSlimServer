package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.LibraryFolders;
import net.haraldkreuzer.jslimserver.core.library.scan.LibraryScanner;
import net.haraldkreuzer.jslimserver.core.menu.settings.RescanMenu;
import net.haraldkreuzer.jslimserver.core.library.ScanRequest;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScanRequestsTest {

    private final LibraryScanner scanner = mock(LibraryScanner.class);
    private final LibraryFolders folders = mock(LibraryFolders.class);
    private final ScanRequests requests = new ScanRequests(scanner, folders, mock(Translations.class),
            mock(RescanMenu.class));

    private static Request rescan(Map<String, Object> params) {
        return new Request(null, Operation.of("rescan", false), new HashMap<>(params));
    }

    @Test
    void aFolderGoesToTheScanner_whichDecidesWhetherItIsAMusicFolder() {
        // no folder is ignored here any more (Perl: getInactiveMediaDirs; only music here)
        when(folders.mediaDirs()).thenReturn(List.of("C:\\music"));
        Path elsewhere = Path.of("D:\\elsewhere").toAbsolutePath();
        Request request = rescan(Map.of("_mode", "full", "_singledir", FileUrls.fileURLFromPath(elsewhere)));

        requests.rescan(request);

        verify(scanner).scan(new ScanRequest.Changes(Optional.of(elsewhere)));
        assertThat(request.whenDone()).isDone();
        assertThat(request.isStatusError()).isFalse();
    }

    /** Perl: pathFromFileURL leaves a path that is no file URL as it is */
    @Test
    void aFolderAsAPath_keepsItsDrive() {
        when(folders.mediaDirs()).thenReturn(List.of("C:\\music"));
        Path elsewhere = Path.of("D:\\elsewhere").toAbsolutePath();
        requests.rescan(rescan(Map.of("_mode", "full", "_singledir", elsewhere.toString().replace('\\', '/'))));
        verify(scanner).scan(new ScanRequest.Changes(Optional.of(elsewhere)));
    }

    @Test
    void withoutMusicFoldersNothingIsScanned() {
        when(folders.mediaDirs()).thenReturn(List.of());
        Request request = rescan(Map.of());

        requests.rescan(request);

        verify(scanner, never()).scan(any());
        assertThat(request.whenDone()).isDone();
        assertThat(request.isStatusError()).isFalse();
    }
}
