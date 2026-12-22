package net.haraldkreuzer.jslimserver.core.library.scan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Several values in one tag (Perl: Slim::Music::Info::splitTag, the pref splitList) */
class SplitTagTest {

    @Test
    void theSeparatorsOfTheSetting_splitTheTag() {
        assertThat(LibraryEntries.splitTag("Simon; Garfunkel", ";")).containsExactly("Simon", "Garfunkel");
        assertThat(LibraryEntries.splitTag("Simon / Garfunkel", "; /")).containsExactly("Simon", "Garfunkel");
        // nothing to split, or no separators: the tag as it is
        assertThat(LibraryEntries.splitTag("Simon & Garfunkel", "; /")).containsExactly("Simon & Garfunkel");
        assertThat(LibraryEntries.splitTag("Simon; Garfunkel", "")).containsExactly("Simon; Garfunkel");
        // Perl: Bug 774 — these genres stay whole
        assertThat(LibraryEntries.splitTag("Rock & Roll", "&")).containsExactly("Rock & Roll");
    }

    @Test
    void twoKindsOfSeparators_splitThePartsOfEachOther() {
        // Unlike Perl: Perl gives A, "B / C", "A; B", C
        assertThat(LibraryEntries.splitTag("A; B / C", "; /")).containsExactly("A", "B", "C");
    }

    @Test
    void aVorbisList_staysAsItIs() {
        assertThat(LibraryEntries.names(List.of("A; B", "C"), ";")).containsExactly("A; B", "C");
    }
}
