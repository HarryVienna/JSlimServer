package net.haraldkreuzer.jslimserver.core.library;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits multi-value tag strings (artist, genre, etc.) on the configured {@code splitList} separators and NUL
 * (Perl: Slim::Music::Info::splitTag).
 */
public final class TagSplitter {

    /** Perl: Bug 774 - Splitting these genres is probably not what the user wants. */
    private static final Pattern NO_SPLIT = Pattern.compile("^\\s*(R\\s*&\\s*B|Rock\\s*&\\s*Roll)\\s*$",
            Pattern.CASE_INSENSITIVE);

    private TagSplitter() {
    }

    /**
     * The names of a tag (Perl: splitTag of the tag hash): several values, a Vorbis comment array, are names as they
     * are; a single value is split at the split list.
     */
    public static List<String> names(List<String> values, String splitList) {
        return values.size() == 1 ? splitTag(values.getFirst(), splitList) : values;
    }

    /**
     * Perl: Slim::Music::Info::splitTag($tag) — splits a multi-value tag ("Alternative; Indie Rock")
     * on each separator of the splitList pref and on NUL. Returns the whole tag if nothing splits.
     */
    public static List<String> splitTag(String tag, String splitList) {
        if (NO_SPLIT.matcher(tag).matches()) return List.of(tag);

        List<String> separators = new ArrayList<>();
        if (splitList != null && !splitList.isBlank()) {
            separators.addAll(List.of(splitList.trim().split("\\s+")));
            separators.add("\u0000");
        }

        List<String> parts = List.of(tag);
        for (String splitOn : separators) {
            List<String> next = new ArrayList<>();
            for (String part : parts) {
                List<String> temp = new ArrayList<>();
                for (String item : part.split(Pattern.quote(splitOn))) {
                    item = item.strip();
                    if (!item.isEmpty()) temp.add(item);
                }
                // a part is replaced only if it has been split
                if (temp.size() > 1) next.addAll(temp);
                else next.add(part);
            }
            parts = next;
        }

        // the split parts, or just the whole tag if there hasn't been any splitting
        return parts.size() > 1 ? parts : List.of(tag);
    }
}
