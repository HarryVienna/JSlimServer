package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestTexts;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** jiveplaylists (Perl: Jive.pm jivePlaylistsCommand): SqueezePlay asks back before a playlist is deleted */
class SavedPlaylistRequestsTest {

    private final SavedPlaylistRequests requests = new SavedPlaylistRequests(null, null, null, TestTexts.TRANSLATIONS);

    private Request jiveplaylists(Object... params) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < params.length; i += 2) map.put((String) params[i], params[i + 1]);
        Request request = new Request(null, Operation.of("jiveplaylists", false), map);
        requests.jivePlaylistsCommand(request);
        return request;
    }

    /** Perl: cancel, or "Delete <title>", which runs playlists delete with the playlist's id */
    @Test
    @SuppressWarnings("unchecked")
    void delete_asksBack() {
        Request request = jiveplaylists("_cmd", "delete", "playlist_id", "12", "title", "Mix", "url", "file:///mix.m3u");

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        List<Map<String, Object>> menu = (List<Map<String, Object>>) request.getResult("item_loop");
        assertThat(menu).extracting(item -> item.get("text")).containsExactly("Cancel", "Delete Mix");
        Map<String, Object> go = (Map<String, Object>) ((Map<String, Object>) menu.get(1).get("actions")).get("go");
        assertThat(go.get("cmd")).isEqualTo(List.of("playlists", "delete"));
        assertThat((Map<String, Object>) go.get("params")).containsEntry("playlist_id", "12");
    }

    /** Unlike Perl (it built the menu of the command "undef"): without a command the request is wrong */
    @Test
    void withoutCommand_badParams() {
        assertThat(jiveplaylists("title", "Mix").getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
    }
}
