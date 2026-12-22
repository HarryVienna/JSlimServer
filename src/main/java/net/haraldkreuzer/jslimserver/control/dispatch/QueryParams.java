package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.IndexBar;
import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.SearchPatterns;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The LMS forms of the parameters of the library queries: paging, ids, roles, "specified", search terms. */
final class QueryParams {

    private QueryParams() {
    }

    /** Perl: LIMIT ?,? only if ( $index =~ /^\d+$/ && $quantity =~ /^\d+$/ ) — the offset, else null */
    static Long offset(Object index, Object quantity) {
        return isDigits(index) && isDigits(quantity) ? Long.valueOf(index.toString()) : null;
    }

    /** The row count of LIMIT ?,? (see {@link #offset}), else null */
    static Long limit(Object index, Object quantity) {
        return isDigits(index) && isDigits(quantity) ? Long.valueOf(quantity.toString()) : null;
    }

    /** Perl truth of a parameter: the value if it is true, else null ("" and "0" are false) */
    static String ifTrue(String s) {
        return PerlUtils.isTrue(s) ? s : null;
    }

    /** Perl: Slim::Utils::Misc::specified — defined and not empty */
    static boolean specified(String s) {
        return s != null && !s.isEmpty();
    }

    private static boolean isDigits(Object o) {
        return o != null && o.toString().matches("^\\d+$");
    }

    /** The LIKE patterns of a search term (see {@link SearchPatterns#of}) */
    static List<String> searchPatterns(String search, boolean searchSubString) {
        return SearchPatterns.of(search, searchSubString);
    }

    /**
     * An id parameter: null if not given; an id that is no number matches nothing (Perl compares it in the SQL), so it
     * becomes -1
     */
    static Long id(String s) {
        if (s == null) return null;
        try {
            return Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** A list of ids, comma separated (Perl: split /,/ of genre_id) */
    static List<Long> ids(String s) {
        if (s == null) return null;
        return Arrays.stream(s.split(",")).map(QueryParams::id).toList();
    }

    /** A year parameter (see {@link #id}) */
    static Integer year(String s) {
        Long y = id(s);
        return y == null ? null : (int) (long) y;
    }

    /**
     * The roles of role_id: names or role ids, comma separated; null if the parameter is false. Unlike Perl: Perl
     * passes an unknown role into the SQL; it is left out here
     */
    static List<ContributorRole> roles(String roleId) {
        if (!PerlUtils.isTrue(roleId)) return null;
        List<ContributorRole> roles = new ArrayList<>();
        for (String r : roleId.split(",")) {
            String name = ContributorRole.roleToType(r.trim());
            try {
                roles.add(ContributorRole.valueOf(name != null ? name : r.trim()));
            } catch (IllegalArgumentException e) {
                // an unknown role
            }
        }
        return roles;
    }

    /** _index and _quantity as the part of a list they ask for (Perl: normalize, LIMIT only for digits) */
    static ListPage.Range range(Object index, Object quantity) {
        return new ListPage.Range(index != null ? (long) PerlUtils.toNumber(index) : null,
                quantity != null ? (long) PerlUtils.toNumber(quantity) : null);
    }

    /** The index bar as the LMS answers it: [[key, count], ...] (Perl: indexList) */
    static List<List<Object>> indexList(IndexBar bar) {
        List<List<Object>> list = new ArrayList<>();
        for (IndexBar.Key key : bar.keys()) list.add(new ArrayList<>(List.of(key.key(), key.count())));
        return list;
    }

    /** Perl: substr $x, 0, 1 — "" for an undefined value (the textkey of the list answers) */
    static String firstChar(String s) {
        return IndexBar.keyOf(s);
    }

}
