package net.haraldkreuzer.jslimserver.core.favorites;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Where a favorite is in the tree: its position in the top level, then in each folder below (Perl: the index
 * "2.0.1"). The empty path is the top level itself.
 */
public record FavoritePath(List<Integer> indices) {

    public static final FavoritePath TOP = new FavoritePath(List.of());

    public FavoritePath {
        indices = List.copyOf(indices);
        if (indices.stream().anyMatch(i -> i < 0)) throw new IllegalArgumentException("negative index: " + indices);
    }

    public static FavoritePath of(Integer... indices) {
        return new FavoritePath(List.of(indices));
    }

    /** "2.0.1"; empty or missing: the top level; not a path of numbers: none */
    public static Optional<FavoritePath> parse(String text) {
        if (text == null || text.isEmpty()) return Optional.of(TOP);
        if (!text.matches("\\d+(\\.\\d+)*")) return Optional.empty();
        List<Integer> indices = new ArrayList<>();
        for (String part : text.split("\\.")) indices.add(Integer.parseInt(part));
        return Optional.of(new FavoritePath(indices));
    }

    /** the path of the entry at this position below this one */
    public FavoritePath child(int index) {
        List<Integer> longer = new ArrayList<>(indices);
        longer.add(index);
        return new FavoritePath(longer);
    }

    public boolean isTop() {
        return indices.isEmpty();
    }

    @Override
    public String toString() {
        return indices.stream().map(String::valueOf).collect(Collectors.joining("."));
    }
}
