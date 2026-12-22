package net.haraldkreuzer.jslimserver.control.dispatch;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The address under which the clients get an external image (Perl: Slim::Web::ImageProxy proxiedImage): the server
 * fetches it and resizes it to the spec of the request (the route /imageproxy of the web). The one rule for every
 * image the server hands out, from the menus, the queue and the status.
 */
public final class ImageProxy {

    private static final Pattern EXTERNAL = Pattern.compile("(?i)^https?:.*");
    private static final Pattern EXTENSION = Pattern.compile("(\\.(?:jpg|jpeg|png|gif))", Pattern.CASE_INSENSITIVE);

    private ImageProxy() {
    }

    /**
     * Perl: proxiedImage — an external http(s) URL as the address of the proxy, any other unchanged (a cover id, a
     * path of the server, null). Squeezeplay needs an extension: that of the URL, else .png (whatever the image is).
     * <p>
     * Unlike Perl: every external image goes through the proxy. Perl proxies only with the
     * pref useLocalImageproxy, --nomysqueezebox or a handler registered for the URL; the old controllers cannot load
     * https, and the proxy resizes to what the client asks.
     */
    public static String proxiedImage(String url) {
        if (url == null || !EXTERNAL.matcher(url).matches()) return url;
        Matcher ext = EXTENSION.matcher(url);
        String extension = ext.find() ? ext.group(1).toLowerCase(Locale.ROOT).replace("jpeg", "jpg") : ".png";
        return "/imageproxy/" + uriEscape(url) + "/image" + extension;
    }

    /** Perl: uri_escape_utf8 — everything but the unreserved characters */
    private static String uriEscape(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A")
                .replace("%7E", "~");
    }
}
