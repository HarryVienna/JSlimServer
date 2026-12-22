package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.IndexBar.Key;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The index bar of a list (Perl: Queries.pm _createIndexList). */
class IndexBarTest {

    @Test
    void countsTheEntriesPerKey() {
        assertThat(IndexBar.of(List.of("A", "A", "B", "D", "D", "D")).keys())
                .containsExactly(new Key("A", 2), new Key("B", 1), new Key("D", 3));
    }

    @Test
    void anUndefinedKeyIsTheEmptyString() {
        assertThat(IndexBar.of(Arrays.asList(null, "A")).keys()).containsExactly(new Key("", 1), new Key("A", 1));
    }

    @Test
    void aKeyAgainAfterOthersMergesTheEntriesInBetween() {
        // Perl: some sort orders trick us (Danish Å == AA) — "A" again after "B" goes with the last entry
        assertThat(IndexBar.of(List.of("A", "B", "A")).keys()).containsExactly(new Key("A", 1), new Key("B", 2));
        // a non-ASCII key merges everything since its first occurrence
        assertThat(IndexBar.of(List.of("Ä", "B", "Ä")).keys()).containsExactly(new Key("Ä", 3));
    }

    @Test
    void aKeyAtTheStart() {
        assertThat(IndexBar.of(List.of("B")).withFirst("#", 1).keys()).containsExactly(new Key("#", 1), new Key("B", 1));
    }

    @Test
    void theKeyOfAnEntryIsTheFirstCharacterOfItsSortName() {
        assertThat(IndexBar.keyOf(null)).isEmpty();
        assertThat(IndexBar.keyOf("BEATLES")).isEqualTo("B");
    }
}
