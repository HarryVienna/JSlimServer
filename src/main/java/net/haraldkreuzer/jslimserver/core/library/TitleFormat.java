package net.haraldkreuzer.jslimserver.core.library;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A title format such as "TRACKNUM. TITLE (ARTIST)", parsed into its elements and the text around them (Perl:
 * Slim::Music::TitleFormatter _parseFormat, _fillFormat). Filled with the values of a track:
 * <ul>
 * <li>an element is a word of {@link TitleElement}, standing apart from other words; any other text stays as it is;
 * <li>the text before an element shows only if the element has a value and an element before it had one
 * ("TRACKNUM. TITLE" without a number is the title alone); the text before the first element and after the last one
 * shows with the value of that element;
 * <li>brackets () [] {} "" '' around a part go with it: "TITLE (ARTIST)" without an artist is the title alone. The part
 * in brackets is a format itself.
 * </ul>
 */
public sealed interface TitleFormat {

    /** A format without elements: its text */
    record Text(String text) implements TitleFormat {
    }

    /** A format that is one element */
    record Element(TitleElement element) implements TitleFormat {
    }

    /** A format with elements: its parts in order */
    record Parts(List<Part> parts) implements TitleFormat {
    }

    /**
     * A part of a format
     *
     * @param prefix shown before the value if an earlier part had one
     * @param own    shown before the value whenever it has one: the text the format starts with, an opening bracket
     * @param value  the element, or the format in brackets
     * @param suffix shown after the value: a closing bracket, the text the format ends with
     */
    record Part(String prefix, String own, TitleFormat value, String suffix) {
    }

    /**
     * Perl: infoFormat — the text of the format with these values of the elements (null: no value), empty if no
     * element has one; "%2F%" in it is "/"
     */
    default String text(Function<TitleElement, String> values) {
        return Parsing.ESCAPED.matcher(fill(values)).replaceAll(m -> Matcher.quoteReplacement(
                String.valueOf((char) Integer.parseInt(m.group(1), 16))));
    }

    /** Perl: _fillFormat — the text of the format with these values, before {@link #text} unescapes it */
    default String fill(Function<TitleElement, String> values) {
        return switch (this) {
            case Text text -> text.text();
            case Element element -> {
                String value = values.apply(element.element());
                yield value != null ? value : "";
            }
            case Parts parts -> {
                StringBuilder output = new StringBuilder();
                boolean hasPrevious = false;
                for (Part part : parts.parts()) {
                    String value = part.value().fill(values);
                    if (value.isBlank()) continue;
                    // the prefix only if some previous element also had a value
                    if (hasPrevious) output.append(part.prefix());
                    output.append(part.own()).append(value).append(part.suffix());
                    hasPrevious = true;
                }
                yield output.toString();
            }
        };
    }

    /** Perl: _parseFormat */
    static TitleFormat parse(String format) {
        TitleElement single = TitleElement.of(format);
        if (single != null) return new Element(single);

        // find bracketed items so that we can collapse them correctly: each becomes a placeholder
        List<String> placeholders = new ArrayList<>();
        StringBuilder marked = new StringBuilder();
        String rest = format;
        Matcher open;
        while ((open = Parsing.BRACKET.matcher(rest)).find()) {
            char bracket = rest.charAt(open.start());
            marked.append(rest, 0, open.start() + 1);
            rest = rest.substring(open.start() + 1);
            int close = rest.indexOf(Parsing.CLOSING.get(bracket), 1);
            if (close > 0) {
                placeholders.add(rest.substring(0, close));
                marked.append(Parsing.PLACEHOLDER).append(rest.charAt(close));
                rest = rest.substring(close + 1);
            }
        }
        marked.append(rest);

        // break up the format into separators and elements
        List<String> texts = new ArrayList<>();
        List<String> words = new ArrayList<>();
        Matcher element = Parsing.ELEMENT.matcher(marked);
        int end = 0;
        while (element.find()) {
            texts.add(element.group(1));
            words.add(element.group(2));
            end = element.end();
        }
        // pure text
        if (words.isEmpty()) return new Text(format);

        int last = words.size() - 1;
        String[] prefixes = texts.toArray(String[]::new);
        String[] owns = new String[words.size()];
        String[] suffixes = new String[words.size()];
        Arrays.fill(owns, "");
        Arrays.fill(suffixes, "");
        // the first item will never have anything before it, and anything after the last goes with it
        owns[0] = prefixes[0];
        prefixes[0] = "";
        suffixes[last] = marked.substring(end);

        List<Part> parts = new ArrayList<>();
        int placeholder = 0;
        for (int i = 0; i < words.size(); i++) {
            TitleFormat value;
            if (words.get(i).equals(Parsing.PLACEHOLDER)) {
                value = parse(placeholders.get(placeholder++));
                // the closing bracket from the text after it, the opening one from the text before it
                if (i < last) {
                    suffixes[i] = prefixes[i + 1].substring(0, 1);
                    prefixes[i + 1] = prefixes[i + 1].substring(1);
                }
                if (i > 0) {
                    owns[i] = prefixes[i].substring(prefixes[i].length() - 1);
                    prefixes[i] = prefixes[i].substring(0, prefixes[i].length() - 1);
                }
            } else {
                value = new Element(TitleElement.of(words.get(i)));
            }
            parts.add(new Part(prefixes[i], owns[i], value, suffixes[i]));
        }
        return new Parts(List.copyOf(parts));
    }

    /** The patterns of {@link #parse} */
    final class Parsing {

        private static final String PLACEHOLDER = "_PLACEHOLDER_";

        /** Perl: s/%([0-9a-fA-F][0-9a-fA-F])%/chr(hex($1))/eg */
        private static final Pattern ESCAPED = Pattern.compile("%([0-9a-fA-F]{2})%");

        private static final Pattern BRACKET = Pattern.compile("[{\\[(\"']");

        private static final Map<Character, Character> CLOSING =
                Map.of('(', ')', '[', ']', '{', '}', '"', '"', '\'', '\'');

        /** Text, then an element standing apart from other words; the longer word first (FILE.EXT before FILE) */
        private static final Pattern ELEMENT = Pattern.compile("(.*?)\\b("
                + Arrays.stream(TitleElement.values()).map(TitleElement::token)
                .sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote)
                .collect(Collectors.joining("|")) + "|" + PLACEHOLDER + ")\\b", Pattern.UNICODE_CHARACTER_CLASS);

        private Parsing() {
        }
    }
}
