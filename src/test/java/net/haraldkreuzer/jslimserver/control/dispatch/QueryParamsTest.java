package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.IndexBar;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The LMS forms of the parameters and of the index list of the library queries. */
class QueryParamsTest {

    @Test
    void theIndexListIsAListOfKeyAndCount() {
        assertThat(QueryParams.indexList(IndexBar.of(List.of("A", "A", "B"))))
                .containsExactly(List.of("A", 2), List.of("B", 1));
    }

    @Test
    void pagingOnlyWithDigits() {
        assertThat(QueryParams.offset("10", "5")).isEqualTo(10L);
        assertThat(QueryParams.limit(10, 5)).isEqualTo(5L);
        assertThat(QueryParams.offset("-", "5")).isNull();
        assertThat(QueryParams.limit(0, null)).isNull();
    }

    @Test
    void aFalseParameterIsNoParameter() {
        assertThat(QueryParams.ifTrue("0")).isNull();
        assertThat(QueryParams.ifTrue("")).isNull();
        assertThat(QueryParams.ifTrue(null)).isNull();
        assertThat(QueryParams.ifTrue("ALBUMARTIST")).isEqualTo("ALBUMARTIST");
    }

    @Test
    void firstCharOfAnUndefinedValueIsEmpty() {
        assertThat(QueryParams.firstChar(null)).isEmpty();
        assertThat(QueryParams.firstChar("Beatles")).isEqualTo("B");
    }

    @Test
    void anIdThatIsNoNumberMatchesNothing() {
        assertThat(QueryParams.id(null)).isNull();
        assertThat(QueryParams.id("161")).isEqualTo(161L);
        assertThat(QueryParams.id("")).isEqualTo(-1L);
        assertThat(QueryParams.ids("3,4")).containsExactly(3L, 4L);
        assertThat(QueryParams.year("2006")).isEqualTo(2006);
    }

    @Test
    void rolesByNameOrId() {
        assertThat(QueryParams.roles("ALBUMARTIST,ARTIST"))
                .containsExactly(ContributorRole.ALBUMARTIST, ContributorRole.ARTIST);
        assertThat(QueryParams.roles("2")).containsExactly(ContributorRole.COMPOSER);
        assertThat(QueryParams.roles("0")).isNull();
        assertThat(QueryParams.roles(null)).isNull();
    }
}
