package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.control.dispatch.Request;

/**
 * Perl: XMLBrowser cliQuery, bug 14100 — a request of SqueezePlay with newWindow sends no _index and _quantity, so
 * its tagged params land in their places; they become params again and the page is 0 and 200. For every query that
 * Perl answers with XMLBrowser cliQuery (My Music, the global search, the favorites, the feeds of the plugins, the
 * menus of the core).
 */
final class NewWindowParams {

    private NewWindowParams() {
    }

    static void restore(Request request) {
        restore(request, "_index", 0);
        restore(request, "_quantity", 200);
    }

    private static void restore(Request request, String name, int value) {
        Object param = request.getParams().get(name);
        if (param == null || !param.toString().contains(":")) return;
        String[] kv = param.toString().split(":", 2);
        request.addParam(kv[0], kv[1]);
        request.addParam(name, value);
    }
}
