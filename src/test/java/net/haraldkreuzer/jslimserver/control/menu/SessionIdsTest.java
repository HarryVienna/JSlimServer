package net.haraldkreuzer.jslimserver.control.menu;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SessionIdsTest {

    /** The clock alone repeats within a millisecond: ids made at once must still differ */
    @Test
    void idsMadeAtOnceDiffer() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 1000; i++) ids.add(SessionIds.create());
        assertThat(ids).hasSize(1000).allMatch(id -> id.matches("[0-9a-f]{8}"));
    }
}
