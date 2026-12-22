package net.haraldkreuzer.jslimserver.core.device;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayerIdTest {

    @Test
    void oneFormForEverySpelling() {
        PlayerId radio = new PlayerId("00:04:20:2b:05:91");

        assertThat(PlayerId.of("00:04:20:2B:05:91")).isEqualTo(radio);
        assertThat(PlayerId.of("00-04-20-2b-05-91")).isEqualTo(radio);
        assertThat(new PlayerId("00:04:20:2B:05:91").value()).isEqualTo("00:04:20:2b:05:91");
        assertThat(radio).hasToString("00:04:20:2b:05:91");
    }

    @Test
    void theFileNameHasNoColons() {
        assertThat(PlayerId.of("00:04:20:2b:05:91").fileName()).isEqualTo("00-04-20-2b-05-91");
    }

    @Test
    void onlyMacAddresses() {
        for (String id : List.of("", "00:04:20:2b:05", "00:04:20:2b:05:91:00", "00:04:20:2g:05:91",
                "0004202b0591", "00-04-20-2b-05-91", "192.168.0.10"))
            assertThatThrownBy(() -> new PlayerId(id)).as(id).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whetherATextIsAPlayerId() {
        assertThat(PlayerId.isValid("8F:A6:61:1A:0E:39")).isTrue();
        assertThat(PlayerId.isValid("00-04-20-2b-05-91")).isTrue();
        assertThat(PlayerId.isValid("192.168.0.43:35849")).isFalse();
        assertThat(PlayerId.isValid(null)).isFalse();
    }
}
