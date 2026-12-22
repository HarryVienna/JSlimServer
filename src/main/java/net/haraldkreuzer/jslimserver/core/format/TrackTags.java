package net.haraldkreuzer.jslimserver.core.format;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The tags of an audio file under the names Perl's format modules give them (Perl: the hash of
 * Slim::Formats::*::getTag after _doTagMapping — TITLE, ALBUM, ARTIST, ALBUMARTIST, TRACKNUM, DISC, DISCC, YEAR,
 * GENRE …). A tag can have several values (a Vorbis comment given twice, an ID3 frame with several strings). A map,
 * because the names are the file's: any comment a file has is kept, plugins may read it.
 */
public record TrackTags(Map<String, List<String>> values) {

    public TrackTags {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        values.forEach((key, list) -> {
            if (!list.isEmpty()) copy.put(key, List.copyOf(list));
        });
        values = Collections.unmodifiableMap(copy);
    }

    public static TrackTags empty() {
        return new TrackTags(Map.of());
    }

    /** All values of a tag; empty if the file has none */
    public List<String> all(String key) {
        return values.getOrDefault(key, List.of());
    }

    /** The first value as the file has it */
    public Optional<String> first(String key) {
        List<String> list = all(key);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    /** The first value that is not blank, trimmed */
    public Optional<String> firstTrimmed(String key) {
        return all(key).stream().filter(v -> v != null && !v.isBlank()).map(String::trim).findFirst();
    }

    /** The values that are not blank, trimmed */
    public List<String> allTrimmed(String key) {
        return all(key).stream().filter(v -> v != null && !v.isBlank()).map(String::trim).toList();
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    /** A tag map being built: values in the order found, a key given twice gets both (Perl: an array ref) */
    public static final class Builder {
        private final Map<String, List<String>> values = new LinkedHashMap<>();

        public Builder add(String key, String value) {
            if (value != null) values.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
            return this;
        }

        public Builder addAll(String key, List<String> list) {
            list.forEach(value -> add(key, value));
            return this;
        }

        /** Perl: $tags->{$new} = delete $tags->{$old} — the values move to the new name, replacing its own */
        public Builder rename(String from, String to) {
            List<String> moved = values.remove(from);
            if (moved != null) values.put(to, moved);
            return this;
        }

        public Builder set(String key, List<String> list) {
            values.put(key, new ArrayList<>(list));
            return this;
        }

        public Builder remove(String key) {
            values.remove(key);
            return this;
        }

        public List<String> get(String key) {
            return values.getOrDefault(key, List.of());
        }

        public boolean has(String key) {
            return values.containsKey(key);
        }

        public TrackTags build() {
            return new TrackTags(values);
        }
    }
}
