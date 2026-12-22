package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.control.settings.ServerPrefs;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * {@code pref <name> ?} and {@code pref <name> <value>} for the server (Perl: Slim::Control::Queries prefQuery,
 * Slim::Control::Commands prefCommand without a client). The names are the LMS names of {@link ServerPrefs}; a name
 * with a namespace other than {@code server:} keeps it ({@code plugin.datetime:timeFormat}); one the server does not know
 * has no value.
 */
@Component
public class ServerPrefRequests implements CommandRegistrar {

    private final ServerPrefs serverPrefs;

    public ServerPrefRequests(ServerPrefs serverPrefs) {
        this.serverPrefs = serverPrefs;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("pref", "_prefname", "?"), 0, 1, 0, this::query);
        registry.addDispatch(List.of("pref", "_prefname", "_newvalue"), 0, 0, 1, this::command);
    }

    /** Perl: prefQuery — the value in the LMS form, an empty one for an unknown name */
    public void query(Request request) {
        String name = request.getParam("_prefname");
        if (name == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String serverName = serverName(name);
        request.addResult("_p2", serverPrefs.read(serverName).orElse(null));
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: prefCommand — a value the setting does not take changes nothing; the command is done anyway */
    public void command(Request request) {
        String name = request.getParam("_prefname");
        Object value = newValue(request);
        if (name == null || value == null) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String serverName = serverName(name);
        serverPrefs.write(serverName, value);
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: $request->getParam('value') || $request->getParam('_newvalue'), a leading "value:" removed. The value as
     * it came: a list of JSON-RPC stays a list (Perl: an array ref, e.g. mediadirs), anything else is its text.
     */
    static Object newValue(Request request) {
        Object value = raw(request, "value");
        if (value == null || "".equals(value) || "0".equals(value)) value = raw(request, "_newvalue");
        if (value instanceof String s && s.startsWith("value:")) value = s.substring("value:".length());
        return value;
    }

    private static Object raw(Request request, String key) {
        Object value = request.getParams().get(key);
        return value == null || value instanceof List<?> ? value : value.toString();
    }

    /** The name without the namespace {@code server:}; another namespace stays (Perl: name.space.pref:) */
    static String serverName(String name) {
        int colon = name.indexOf(':');
        if (colon <= 0 || colon == name.length() - 1) return name;
        return name.substring(0, colon).equals("server") ? name.substring(colon + 1) : name;
    }
}
