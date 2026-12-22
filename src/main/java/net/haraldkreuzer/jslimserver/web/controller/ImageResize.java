package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.web.ImageSpec;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;

/**
 * The one resizer of the server's images (Perl: Slim::Utils::GDResizer resize, with Image::Scale keep_aspect): the
 * covers of the library, the images of the proxy, the icons of the server.
 */
final class ImageResize {

    private ImageResize() {
    }

    /**
     * The image in a format the server can answer with
     *
     * @param data     the bytes
     * @param format   jpg, png, gif (or another format ImageIO names, if the original is given back unchanged)
     * @param original the bytes are the original, unchanged
     */
    record Resized(byte[] data, String format, boolean original) {

        String contentType() {
            return "image/" + (format.equals("jpg") ? "jpeg" : format);
        }
    }

    /**
     * Perl: GDResizer resize. Without a size the original comes back if no other format is asked. The format is the
     * requested one, else jpg stays jpg and everything else becomes png; in the modes m and p a jpg becomes png when
     * the box has another aspect than the image (Perl: bug 17140 — also with X, whose side counts as 0). Padding
     * is transparent in a png, black in a jpg (Image::Scale: bgcolor 0x000000).
     *
     * @return null if the bytes are no image ImageIO can read
     */
    static Resized resize(byte[] original, ImageSpec spec) throws IOException {
        String inFormat;
        BufferedImage in;
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(original))) {
            Iterator<ImageReader> readers = stream != null ? ImageIO.getImageReaders(stream) : null;
            if (readers == null || !readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream);
                inFormat = format(reader.getFormatName());
                in = reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (in == null) return null;

        String explicit = spec.extension() != null ? format(spec.extension()) : null;
        // Short-circuit if no width/height specified, and formats match, return original image
        if (!spec.sized() && (explicit == null || explicit.equals(inFormat))) return new Resized(original, inFormat, true);

        int inW = in.getWidth();
        int inH = in.getHeight();
        String format = explicit != null ? explicit : inFormat.equals("jpg") ? "jpg" : "png";
        int width = spec.width();
        int height = spec.height();
        if (width == 0 && height == 0) {
            width = inW;
            height = inH;
        }

        switch (spec.mode()) {
            case 'm', 'p' -> {
                // Bug 17140, switch to png if image will contain any padded space
                if (!format.equals("png")) {
                    if (width != 0 && (double) inH / inW != (double) height / width) format = "png";
                    else if (height != 0 && (double) inW / inH != (double) width / height) format = "png";
                }
                // requested size is larger than original - don't upscale
                if (width > inW && height > inH) {
                    if ((double) inH / inW > 1) {
                        height = (int) (height * ((double) inW / width));
                        width = inW;
                    } else {
                        width = (int) (width * ((double) inH / height));
                        height = inH;
                    }
                }
            }
            case 'F' -> {
                // Requested size is bigger than original -> return original size
                if (width >= inW && height >= inH) {
                    width = inW;
                    height = inH;
                }
            }
            default -> {
                // Perl: every other mode is o, only use the width
                if (width > inW && height > inH) {
                    width = (double) inH / inW > 1 ? (int) (width * ((double) inH / height)) : inW;
                }
                if (width > 0) height = 0;
            }
        }

        BufferedImage out = draw(in, width, height, !format.equals("png"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(out, format.equals("png") ? "png" : "jpg", bytes);
        return new Resized(bytes.toByteArray(), format.equals("png") ? "png" : "jpg", false);
    }

    /**
     * Image::Scale resize: with one side given the other follows the aspect (truncated); with both the image is fitted
     * into the box and centred (keep_aspect). Measured against the LMS 8.3.0: a box less than a pixel off the aspect
     * (41x41 of 200x197) has no border, the image fills it.
     */
    private static BufferedImage draw(BufferedImage in, int width, int height, boolean jpg) {
        int inW = in.getWidth();
        int inH = in.getHeight();
        int w = width > 0 ? width : Math.max(1, (int) ((double) height * inW / inH));
        int h = height > 0 ? height : Math.max(1, (int) ((double) width * inH / inW));
        int innerW = w;
        int innerH = h;
        double sourceAspect = (double) inW / inH;
        if (width > 0 && height > 0) {
            if (sourceAspect >= (double) w / h) {
                double exact = w / sourceAspect;
                if ((int) ((h - exact) / 2) > 0) innerH = Math.max(1, (int) exact);
            } else {
                double exact = h * sourceAspect;
                if ((int) ((w - exact) / 2) > 0) innerW = Math.max(1, (int) exact);
            }
        }
        BufferedImage out = new BufferedImage(w, h, jpg ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(in.getScaledInstance(innerW, innerH, Image.SCALE_AREA_AVERAGING), (w - innerW) / 2, (h - innerH) / 2,
                null);
        g.dispose();
        return out;
    }

    /** The format by its name: jpg, png, gif … (Perl: _content_type) */
    private static String format(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("jpeg") || lower.equals("jpe") ? "jpg" : lower;
    }
}
