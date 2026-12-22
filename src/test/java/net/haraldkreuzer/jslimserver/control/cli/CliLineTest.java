package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Perl: Slim::Control::Stdio string_to_array, array_to_string; Request::renderAsArray */
class CliLineTest {

    @Test
    void termsAreSplitOnWhitespaceAndUnescaped() {
        assertThat(CliLine.terms("  00%3A04%3A20%3A2b%3A05%3A91 playlist  play \tRock%20%26%20Roll "))
                .containsExactly("00:04:20:2b:05:91", "playlist", "play", "Rock & Roll");
    }

    @Test
    void utf8BytesBecomeCharacters_otherBytesStayLatin1() {
        assertThat(CliLine.terms("Bj%C3%B6rk")).containsExactly("Björk");
        assertThat(CliLine.terms("Bj%F6rk")).containsExactly("Björk");
        // a plus is no space (uri_unescape), a lone % stays
        assertThat(CliLine.terms("a+b 50%")).containsExactly("a+b", "50%");
    }

    @Test
    void formatEscapesLikeUriEscapeUtf8_withThePlayerInFront() {
        assertThat(CliLine.format("00:04:20:2b:05:91", List.of("mixer", "volume", "50")))
                .isEqualTo("00%3A04%3A20%3A2b%3A05%3A91 mixer volume 50");
        assertThat(CliLine.format(null, List.of("search", "Björk & Co (live)*")))
                .isEqualTo("search Bj%C3%B6rk%20%26%20Co%20(live)*");
    }

    @Test
    void renderAsArray_termsParamsResultsAndLoops() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("_index", null);
        params.put("_quantity", null);
        params.put("tags", "al");
        params.put("__hidden", "x");
        Request request = new Request(null, Operation.of("serverstatus", true), params);
        request.setTerms(List.of("serverstatus"));
        request.addResult("lastscan", 1738574921L);
        request.addResult("info total duration", 2754.0);
        request.addResult("_count", 2);
        request.addResult("ids", Arrays.asList(1, 2));
        request.addResultLoop("players_loop", 0, "playerid", "aa");
        request.addResultLoop("players_loop", 0, "_x", "raw");
        request.addResultLoop("players_loop", 1, "playerid", "bb");

        assertThat(request.renderAsArray()).containsExactly("serverstatus", "", "", "tags:al", "lastscan:1738574921",
                "info total duration:2754", "2", "ids:1,2", "playerid:aa", "raw", "playerid:bb");
        assertThat(CliLine.format(null, request.renderAsArray()))
                .startsWith("serverstatus   tags%3Aal lastscan%3A1738574921 info%20total%20duration%3A2754 2");
    }
}
