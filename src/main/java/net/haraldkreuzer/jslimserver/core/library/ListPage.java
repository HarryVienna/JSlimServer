package net.haraldkreuzer.jslimserver.core.library;

import java.util.List;

/**
 * A part of a list of the library and the length of the whole list.
 *
 * @param items the entries of the part, in the order of the list
 * @param total how many entries the whole list has
 */
public record ListPage<T>(List<T> items, int total) {

    public ListPage {
        items = List.copyOf(items);
    }

    /**
     * Which part of a list a client asks for (Perl: the _index and _quantity of the queries and Request.pm normalize).
     *
     * @param index    the first entry, null: not given
     * @param quantity how many entries, null: not given (then all from the start)
     */
    public record Range(Long index, Long quantity) {

        /** The whole list */
        public static final Range ALL = new Range(0L, null);

        /** Perl: normalize($index, $quantity, $count) — whether the part has entries */
        public boolean valid(int count) {
            Long q = quantity == null && index != null ? Long.valueOf(count) : quantity;
            if (q == null || q == 0 || count == 0) return false;
            return (index != null ? index : 0) <= count - 1;
        }

        /** Perl: normalize — the first entry of a valid part */
        public int first() {
            return index != null && index > 0 ? index.intValue() : 0;
        }

        /** Perl: normalize — the last entry of a valid part */
        public int last(int count) {
            long q = quantity == null ? count : quantity;
            return (int) Math.min(first() + q - 1, count - 1);
        }

        /** The SQL offset: only if index and quantity are given (Perl: LIMIT ?,? only for digits) */
        Long offset() {
            return limited() ? index : null;
        }

        /** The SQL row count: only if index and quantity are given */
        Long limit() {
            return limited() ? quantity : null;
        }

        private boolean limited() {
            return index != null && quantity != null && index >= 0 && quantity >= 0;
        }

        Range withIndex(long i) {
            return new Range(i, quantity);
        }

        Range withQuantity(Long q) {
            return new Range(index, q);
        }
    }
}
