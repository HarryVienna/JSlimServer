package net.haraldkreuzer.jslimserver.core.queue;

import java.util.*;

/** The shuffle algorithms of the LMS (Perl: Slim::Player::Playlist fischer_yates_shuffle, balancedShuffle). */
public final class Shuffles {

    private Shuffles() {
    }

    /** Perl: fischer_yates_shuffle — in place */
    public static <T> void fisherYates(List<T> list, Random random) {
        for (int i = list.size() - 1; i > 0; i--) {
            Collections.swap(list, i, random.nextInt(i + 1));
        }
    }

    /**
     * Perl: balancedShuffle — distributes the entries of each group (an artist's tracks) evenly along the list.
     * Unlike Perl: Perl sorts the random weights as strings; a numeric sort gives the same kind of spread.
     *
     * @param groupOf the entries (in their order) with their group
     * @return the entries in shuffled order
     */
    public static <K> List<K> balanced(Map<K, ?> groupOf, Random random) {
        Map<Object, List<K>> grouped = new LinkedHashMap<>();
        groupOf.forEach((key, group) -> grouped.computeIfAbsent(group, g -> new ArrayList<>()).add(key));

        int count = groupOf.size();
        Map<K, Double> weighed = new HashMap<>();

        for (List<K> group : grouped.values()) {
            int itemsCount = group.size();

            // shuffle items within the group
            fisherYates(group, random);

            // define initial offset - randomize to spread across range so not all start at 0
            double offset = random.nextDouble() * (1.0 / itemsCount) * count;
            double spacer = (double) count / itemsCount;

            for (int i = 0; i < itemsCount; i++) {
                double jitter = -(itemsCount / 10.0) + random.nextDouble() * (itemsCount / 10.0 * 2);
                weighed.put(group.get(i), offset + i * spacer + jitter);
            }
        }

        List<K> keys = new ArrayList<>(groupOf.keySet());
        keys.sort(Comparator.comparingDouble(weighed::get));
        return keys;
    }
}
