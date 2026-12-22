package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A line of the CLI (Perl: Slim::Control::Stdio string_to_array, array_to_string): terms separated by spaces, each
 * URL-encoded, the player id in front.
 */
public final class CliLine {

    private CliLine() {
    }

    /**
     * Perl: string_to_array — split on whitespace (split " ", leading whitespace ignored), each term uri_unescape'd;
     * the bytes are read as UTF-8 if they are UTF-8 (Perl: fixEncoding, utf8::decode), else as Latin-1.
     *
     * @param line the bytes of the line, one char per byte (Latin-1)
     */
    public static List<String> terms(String line) {
        List<String> terms = new ArrayList<>();
        for (String term : line.trim().split("\\s+")) {
            if (!term.isEmpty()) terms.add(unescape(term));
        }
        return terms;
    }

    /** Perl: array_to_string — the player id in front if there is one, every term uri_escape_utf8'd, joined by a space */
    public static String format(String playerId, List<String> terms) {
        List<String> all = new ArrayList<>();
        if (playerId != null) all.add(playerId);
        all.addAll(terms);
        List<String> escaped = new ArrayList<>(all.size());
        for (String term : all) escaped.add(PerlUtils.uriEscapeUtf8(term != null ? term : ""));
        return String.join(" ", escaped);
    }

    /** Perl: URI::Escape::uri_unescape (%XX to its byte, nothing else) and utf8::decode */
    static String unescape(String term) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < term.length(); i++) {
            char c = term.charAt(i);
            if (c == '%' && i + 2 < term.length()
                    && Character.digit(term.charAt(i + 1), 16) >= 0 && Character.digit(term.charAt(i + 2), 16) >= 0) {
                bytes.write(Integer.parseInt(term.substring(i + 1, i + 3), 16));
                i += 2;
            } else {
                bytes.write(c & 0xff);
            }
        }
        byte[] b = bytes.toByteArray();
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            // Perl: utf8::decode fails and leaves the bytes
            return new String(b, StandardCharsets.ISO_8859_1);
        }
    }
}
