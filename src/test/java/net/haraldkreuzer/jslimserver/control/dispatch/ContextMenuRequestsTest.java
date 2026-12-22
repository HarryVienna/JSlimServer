package net.haraldkreuzer.jslimserver.control.dispatch;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** contextmenu passes its request on to the info menu (Perl: Queries.pm contextMenuQuery) */
class ContextMenuRequestsTest {

    private final RequestManager manager = mock(RequestManager.class);
    private final ContextMenuRequests requests = new ContextMenuRequests(manager);

    /** Perl: the index and quantity as given — undef when missing, the info menu then answers the count only */
    @Test
    void withoutIndexOrQuantity_theInfoMenuGetsThemEmpty() {
        when(manager.newRequest(any(), any())).thenReturn(new Request(null, Operation.of("trackinfo", "items", true),
                new HashMap<>()));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", "0");
        params.put("_quantity", null);
        params.put("menu", "track");
        params.put("track_id", "7");
        Request request = new Request(null, Operation.of("contextmenu", true), params);

        requests.contextmenu(request);

        verify(manager).newRequest(isNull(),
                eq(Arrays.asList("trackinfo", "items", "0", null, "menu:track", "track_id:7")));
        assertThat(request.isStatusError()).isFalse();
    }
}
