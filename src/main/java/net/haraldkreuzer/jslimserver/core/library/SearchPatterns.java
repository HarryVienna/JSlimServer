package net.haraldkreuzer.jslimserver.core.library;

import java.util.List;

/** The LIKE patterns of a search in the library. */
public final class SearchPatterns {

    private SearchPatterns() {
    }

    /**
     * Perl: Slim::Utils::Text::searchStringSplit($search, $searchSubString) as a flat list of LIKE patterns — either
     * "%FOO%" (pref searchSubString) or the word-start pair "FOO%" / "% FOO%", which the query combines with OR.
     */
    public static List<String> of(String search, boolean searchSubString) {
        String string = SortText.ignoreCase(search, true);
        return searchSubString ? List.of("%" + string + "%") : List.of(string + "%", "% " + string + "%");
    }
}
