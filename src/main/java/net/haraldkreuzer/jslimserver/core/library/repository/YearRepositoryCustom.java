package net.haraldkreuzer.jslimserver.core.library.repository;

import java.util.List;

/** Dynamic year list queries (Perl: the SQL part of Queries.pm yearsQuery). */
public interface YearRepositoryCustom {

    /** fromAlbums: years of albums (hasAlbums) instead of the years table; year: only this year */
    record YearsFilter(boolean fromAlbums, Integer year) {
    }

    int countYears(YearsFilter filter);

    /** Years, newest first */
    List<Long> findYears(YearsFilter filter, Long offset, Long limit);
}
