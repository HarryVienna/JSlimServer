package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders.Kind;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** mediafolder and musicfolder (Perl: Slim::Control::Queries mediafolderQuery, musicfolderQuery) */
class MediaFolderRequestsTest {

    private final MusicFolders folders = mock(MusicFolders.class);
    private final MediaFolderRequests requests = new MediaFolderRequests(folders);

    private static final MusicFolders.Entry ALBUM = new MusicFolders.Entry(7, "Meds", Kind.FOLDER,
            "file:///music/Meds", null, null, null, "M");
    private static final MusicFolders.Entry SONG = new MusicFolders.Entry(8, "01. Meds.flac", Kind.TRACK,
            "file:///music/Meds/01.flac", "abc", "175.4", "flc", "0");
    private static final MusicFolders.Entry LIST = new MusicFolders.Entry(9, "Mix.m3u", Kind.PLAYLIST,
            "file:///music/Mix.m3u", null, null, "ssp", "M");

    private Request request(String command, Object... params) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("_index", "0");
        map.put("_quantity", "10");
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        return new Request(null, Operation.of(command, true), map);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loop(Request request) {
        return (List<Map<String, Object>>) request.getResults().get("folder_loop");
    }

    @Test
    void theEntriesOfTheFolderWithTheirTags() {
        when(folders.page(any(), any())).thenReturn(new ListPage<>(List.of(ALBUM, SONG, LIST), 3));
        Request request = request("musicfolder", "folder_id", "5", "tags", "cdsuto");

        requests.mediafolder(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(request.getResults()).containsEntry("count", 3);
        assertThat(loop(request)).extracting(entry -> entry.get("type")).containsExactly("folder", "track", "playlist");
        assertThat(loop(request).get(1)).containsEntry("id", 8L).containsEntry("filename", "01. Meds.flac")
                .containsEntry("coverid", "abc").containsEntry("duration", "175.4").containsEntry("textkey", "0")
                .containsEntry("url", "file:///music/Meds/01.flac").containsEntry("title", "01. Meds.flac")
                .containsEntry("ct", "flc");
        ArgumentCaptor<MusicFolders.Query> query = ArgumentCaptor.forClass(MusicFolders.Query.class);
        verify(folders).page(query.capture(), any());
        assertThat(query.getValue()).isEqualTo(new MusicFolders.Query(5L, null, "", false, false));
    }

    @Test
    void withAMediaTypeTheMediaHaveItsName_andNoDurationUnlessAudio() {
        MusicFolders.Entry image = new MusicFolders.Entry(10, "cover.jpg", Kind.MEDIA, "file:///music/cover.jpg",
                null, "0", "jpg", "C");
        when(folders.page(any(), any())).thenReturn(new ListPage<>(List.of(image), 1));
        Request request = request("mediafolder", "type", "image", "tags", "du", "recursive", "1");

        requests.mediafolder(request);

        assertThat(loop(request).getFirst()).containsEntry("type", "image").doesNotContainKey("duration")
                .containsKey("url");
        ArgumentCaptor<MusicFolders.Query> query = ArgumentCaptor.forClass(MusicFolders.Query.class);
        verify(folders).page(query.capture(), any());
        assertThat(query.getValue()).isEqualTo(new MusicFolders.Query(null, null, "image", true, false));
    }

    @Test
    void anotherQueryIsNotDispatchedHere() {
        Request request = request("titles");
        requests.mediafolder(request);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_DISPATCH);
    }
}
