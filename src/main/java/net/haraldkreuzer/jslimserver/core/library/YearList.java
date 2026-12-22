package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.repository.YearRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.YearRepositoryCustom.YearsFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The years of the library as a list, newest first, without year 0 (Perl: Slim::Control::Queries yearsQuery).
 */
@Service
public class YearList {

    /**
     * Which years.
     *
     * @param ofAlbums the years of the albums, else of all tracks (Perl: hasAlbums)
     * @param year     only this year, null: all
     */
    public record Filter(boolean ofAlbums, Integer year) {
    }

    private final YearRepository years;

    public YearList(YearRepository years) {
        this.years = years;
    }

    @Transactional(readOnly = true)
    public ListPage<Integer> page(Filter filter, ListPage.Range range) {
        YearsFilter sql = new YearsFilter(filter.ofAlbums(), filter.year());
        int count = years.countYears(sql);
        List<Integer> items = range.valid(count)
                ? years.findYears(sql, range.offset(), range.limit()).stream().map(Long::intValue).toList()
                : List.of();
        return new ListPage<>(items, count);
    }
}
