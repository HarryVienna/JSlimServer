package net.haraldkreuzer.jslimserver.core.library;

import java.util.ArrayList;
import java.util.List;

/**
 * The index bar of a list: the keys (first letters, years) in the order of the list, each with the number of entries
 * it covers (Perl: the indexList of the library queries).
 */
public record IndexBar(List<Key> keys) {

    /** One key of the bar and how many entries of the list follow it */
    public record Key(String key, int count) {
    }

    public IndexBar {
        keys = List.copyOf(keys);
    }

    /**
     * Perl: Queries.pm _createIndexList — the keys of the entries, in the order of the list, grouped. A key that
     * comes again joins the group it had, together with all groups after it; an ASCII letter that is smaller than a
     * letter seen before joins the last group instead (some sort orders trick us: Danish Å == AA).
     *
     * @param entryKeys the key of each entry, in the order of the list (null counts as "")
     */
    public static IndexBar of(List<String> entryKeys) {
        List<String> keys = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();

        for (String c : entryKeys) {
            String ch = c != null ? c : "";
            int i = keys.indexOf(ch);

            if (i >= 0) {
                if (ch.matches("[A-Z]")) {
                    boolean larger = keys.stream().anyMatch(k -> k.matches("[A-Z]") && ch.compareTo(k) < 0);
                    if (larger) i = keys.size() - 1;
                }
                while (i < keys.size() - 1) {
                    keys.removeLast();
                    int merged = counts.removeLast();
                    counts.set(i, counts.get(i) + merged);
                }
                counts.set(counts.size() - 1, counts.getLast() + 1);
            } else {
                keys.add(ch);
                counts.add(1);
            }
        }

        List<Key> bar = new ArrayList<>();
        for (int k = 0; k < keys.size(); k++) bar.add(new Key(keys.get(k), counts.get(k)));
        return new IndexBar(bar);
    }

    /** The key an entry sorts under: the first character of its sort name (Perl: substr $x, 0, 1; "" for none) */
    public static String keyOf(String sortName) {
        return sortName == null || sortName.isEmpty() ? "" : sortName.substring(0, 1);
    }

    /** The same bar with one more key at the start */
    public IndexBar withFirst(String key, int count) {
        List<Key> bar = new ArrayList<>(keys);
        bar.addFirst(new Key(key, count));
        return new IndexBar(bar);
    }
}
