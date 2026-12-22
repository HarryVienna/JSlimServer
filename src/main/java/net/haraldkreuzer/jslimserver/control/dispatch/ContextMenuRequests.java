package net.haraldkreuzer.jslimserver.control.dispatch;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * ['contextmenu', _index, _quantity] — the context menu of an entry, e.g. a track in Squeezer's playback view
 * (contextmenu 0 512 menu:track track_id:… context:playlist playlist_index:…). Perl: Queries.pm contextMenuQuery,
 * "just a wrapper": the answer of ['&lt;menu&gt;info', 'items', _index, _quantity, the other params].
 * <p>
 * The info menus are those of the core ({@link net.haraldkreuzer.jslimserver.control.menu.InfoMenuRequests}).
 */
@Component
public class ContextMenuRequests implements CommandRegistrar {

    private final RequestManager requestManager;

    public ContextMenuRequests(RequestManager requestManager) {
        this.requestManager = requestManager;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("contextmenu", "_index", "_quantity"), 1, 1, 1, this::contextmenu);
    }

    public void contextmenu(Request request) {
        String menu = request.getParam("menu");
        if (menu == null) {
            // if we get here, we punt
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }

        // prep the request params to pass on to the other command
        // (index and quantity as given, null when missing — Perl: undef)
        List<Object> line = new ArrayList<>(Arrays.asList(menu + "info", "items",
                request.getParams().get("_index"), request.getParams().get("_quantity")));
        for (Map.Entry<String, Object> param : request.getParamsCopy().entrySet()) {
            String key = param.getKey();
            if (key.equals("_index") || key.equals("_quantity")) continue;
            line.add(key + ":" + param.getValue());
        }

        // send the command to *info, where * is the param given to the menu command
        Request proxied = requestManager.newRequest(request.getPlayer() != null ? request.getPlayer().id().value() : null, line);
        // Perl: Bug 17357, propagate the connectionID as info handlers cache sessions based on this
        proxied.setConnection(request.getConnection());
        requestManager.execute(proxied);

        // now we have the response in the proxied request that needs to get its output sent via this one
        // (Perl: setRawResults)
        request.clearResults();
        proxied.getResults().forEach(request::addResult);
        request.setStatus(proxied.isStatusError() ? proxied.getStatus() : RequestStatus.DONE);
    }
}
