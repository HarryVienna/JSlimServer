package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.control.settings.ServerPrefs;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ServerPrefRequestsTest {

    private final ServerPrefs prefs = mock(ServerPrefs.class);
    private final ServerPrefRequests requests = new ServerPrefRequests(prefs);

    private static Request request(Map<String, Object> params) {
        return new Request(null, Operation.of("pref", false), new HashMap<>(params));
    }

    @Test
    void aListOfJsonRpcIsSetAsAList() {
        // Perl: the new value of JSON-RPC is an array ref (Material sets mediadirs like this)
        List<String> dirs = List.of("C:\\music", "m:\\CDs\\");
        requests.command(request(Map.of("_prefname", "mediadirs", "_newvalue", dirs)));
        verify(prefs).write("mediadirs", dirs);
    }

    @Test
    void aTextStaysText_withoutValueAndNamespace() {
        requests.command(request(Map.of("_prefname", "server:language", "_newvalue", "value:DE")));
        verify(prefs).write("language", "DE");
        requests.command(request(Map.of("_prefname", "itemsPerPage", "_newvalue", 50)));
        verify(prefs).write("itemsPerPage", "50");
    }
}
