package net.haraldkreuzer.jslimserver;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Java sources are plain text, and their comments explain the code.
 * <p>
 * No control character except tab, CR and LF: a raw one in a string literal (a NUL copied from Perl's "\x00") looks
 * like a space in an editor and makes tools take the file for binary; it belongs in the source as an escape ("\0",
 * "\u0010").
 * <p>
 * No marks of the project's history in a comment: no names, no dates, no ids of work packages, findings or decisions,
 * no paths to the development notes. A comment says what the code does and why; who decided what and when is kept
 * outside the code.
 */
class SourceTextTest {

    /** The marks a comment must not carry */
    private static final Pattern MARKS = Pattern.compile(String.join("|",
            "Harald",                                   // a name
            "\\b\\d{1,2}\\.\\d{1,2}\\.20\\d\\d\\b",     // a date
            "\\bWP\\d+\\b",                             // a work package
            "\\bR\\d-\\d+\\b",                          // a finding of the review
            "\\bU\\d{1,3}\\b",                          // a side finding
            "\\bG[1-8]\\b",                             // a decision on the review
            "\\bE\\d{1,2}[a-z]?\\b",                    // a decision of the architecture
            "\\bF-[A-Z]+\\d*[a-z]?\\b",                 // a decision of a design
            "\\bP\\d[a-z][a-z0-9]*\\b",                 // a step of a phase
            "\\b(BT-|DW|FD|CLI)\\d+[a-z]?\\b",          // an item of a plan
            "DESIGN_", "HANDOVER", "migration/", "docs/", "Abweichung"));

    @Test
    void javaSourcesHaveNoControlCharacters() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path file : javaSources()) {
            byte[] bytes = Files.readAllBytes(file);
            int line = 1;
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xFF;
                if (b == '\n') line++;
                else if ((b < 0x20 && b != '\t' && b != '\r') || b == 0x7F) {
                    found.add("%s:%d byte 0x%02x".formatted(file, line, b));
                }
            }
        }
        assertThat(found).as("control characters in Java sources").isEmpty();
    }

    @Test
    void commentsCarryNoMarksOfTheProjectHistory() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path file : javaSources()) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            boolean inBlock = false;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String comment = null;
                if (inBlock) {
                    comment = line;
                } else {
                    int slashes = line.indexOf("//");
                    int block = line.indexOf("/*");
                    if (block >= 0 && (slashes < 0 || block < slashes)) comment = line.substring(block);
                    else if (slashes >= 0) comment = line.substring(slashes);
                }
                if (comment != null) {
                    Matcher mark = MARKS.matcher(comment);
                    if (mark.find()) found.add("%s:%d %s".formatted(file, i + 1, mark.group()));
                }
                int open = line.lastIndexOf("/*");
                int close = line.lastIndexOf("*/");
                if (open >= 0 && open > close) inBlock = true;
                else if (close >= 0) inBlock = false;
            }
        }
        assertThat(found).as("marks of the project history in comments").isEmpty();
    }

    private static List<Path> javaSources() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src"))) {
            return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
    }
}
