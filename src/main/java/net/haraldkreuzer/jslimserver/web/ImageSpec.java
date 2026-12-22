package net.haraldkreuzer.jslimserver.web;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The resize spec at the end of an image's file name (Perl: Slim::Web::Graphics artworkRequest, parseSpec):
 * {@code WxH[_mode][_bg][.ext]}, e.g. {@code cover_41x41_m.png}, {@code cover_100xX.jpg}, {@code image.png}. The one
 * parser of all image routes (/music, /imageproxy, /html, /plugins).
 * <p>
 * The background colour is accepted and ignored, as in the LMS 8.3.0: GDResizer never hands it to Image::Scale.
 *
 * @param text      the spec as it stands in the name, without the leading underscore ("41x41_m.png", ".png", "")
 * @param width     the width, 0 if not given or X (then from the height and the aspect of the image)
 * @param height    the height, 0 if not given or X
 * @param mode      m (max, the default), p (pad), F (never larger than the original), o (by the width only)
 * @param extension the requested format in lower case ("png", "jpg"), null if none
 */
public record ImageSpec(String text, int width, int height, char mode, String extension) {

    /** Perl: the spec at the end of the base name */
    private static final Pattern SPEC = Pattern.compile("_?((?:[0-9X]+x[0-9X]+)?(?:_\\w)?(?:_[\\da-fA-F]+)?(?:\\.\\w+)?)$");
    /** Perl: parseSpec */
    private static final Pattern PARTS = Pattern.compile("^(?:([0-9X]+)x([0-9X]+))?(?:_(\\w))?(?:_[\\da-fA-F]+)?(?:\\.(\\w+))?$");

    /** The spec of a file name or path (only its last part counts) */
    public static ImageSpec parse(String fileName) {
        String name = fileName.substring(fileName.lastIndexOf('/') + 1);
        Matcher spec = SPEC.matcher(name);
        String text = spec.find() ? spec.group(1) : "";
        Matcher parts = PARTS.matcher(text);
        if (!parts.matches()) return new ImageSpec(text, 0, 0, 'm', null);
        return new ImageSpec(text, size(parts.group(1)), size(parts.group(2)),
                parts.group(3) != null ? parts.group(3).charAt(0) : 'm',
                parts.group(4) != null ? parts.group(4).toLowerCase(Locale.ROOT) : null);
    }

    /**
     * Perl: the size as a number — its leading digits ("5X" is 5), else 0 ("X", "XX"). Unlike Perl, a size larger
     * than an int is none (0) instead of an image of that size.
     */
    private static int size(String value) {
        if (value == null) return 0;
        int digits = 0;
        while (digits < value.length() && Character.isDigit(value.charAt(digits))) digits++;
        if (digits == 0 || digits > 9) return 0;
        return Integer.parseInt(value, 0, digits, 10);
    }

    /** A width or height is asked: the image is resized */
    public boolean sized() {
        return width > 0 || height > 0;
    }

    /** The same spec for another format (Perl: the generic images are png: $spec =~ s/\.\w+$/.png/) */
    public ImageSpec withExtension(String newExtension) {
        int dot = text.lastIndexOf('.');
        String base = dot >= 0 ? text.substring(0, dot) : text;
        return new ImageSpec(base + "." + newExtension, width, height, mode, newExtension);
    }

    /**
     * The path of the original of a path with this spec (Perl: $fullpath =~ s/_${spec}/$ext/): the spec taken off,
     * the extension kept — html/images/radio_41x41_m.png is html/images/radio.png
     */
    public String originalPath(String path) {
        if (text.isEmpty() || !path.endsWith(text)) return path;
        String stem = path.substring(0, path.length() - text.length());
        if (stem.endsWith("_")) stem = stem.substring(0, stem.length() - 1);
        return stem + (extension != null ? "." + extension : "");
    }
}
