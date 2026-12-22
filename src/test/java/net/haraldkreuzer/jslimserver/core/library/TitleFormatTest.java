package net.haraldkreuzer.jslimserver.core.library;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parser against Perl: title-formats.tsv holds what Slim::Music::TitleFormatter (_parseFormat, _fillFormat, the
 * unescaping of infoFormat) makes of each format for the tracks below.
 */
class TitleFormatTest {

    /** The tracks of title-formats.tsv, by their index there */
    private static final List<Map<TitleElement, String>> TRACKS = List.of(
            Map.of(TitleElement.TITLE, "Lucky", TitleElement.TRACKNUM, "3", TitleElement.ARTIST, "Radiohead",
                    TitleElement.ALBUM, "OK Computer", TitleElement.DISC, "2"),
            Map.of(TitleElement.TITLE, "Lucky"),
            Map.of(TitleElement.TITLE, "Lucky", TitleElement.TRACKNUM, "3"),
            Map.of(TitleElement.TITLE, "Lucky", TitleElement.ARTIST, "Radiohead"),
            Map.of(TitleElement.TRACKNUM, "3", TitleElement.ARTIST, "Radiohead"));

    @Test
    void everyFormatGivesWhatPerlGives() throws IOException {
        List<String> expected = new ArrayList<>();
        List<String> actual = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                getClass().getResourceAsStream("/library/title-formats.tsv")), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("#")) continue;
                String[] columns = line.split("\t", -1);
                Map<TitleElement, String> track = TRACKS.get(Integer.parseInt(columns[0]));
                expected.add(line);
                actual.add(columns[0] + "\t" + columns[1] + "\t" + TitleFormat.parse(columns[1]).text(element ->
                        element == TitleElement.FROM ? "from" : element == TitleElement.BY ? "by" : track.get(element)));
            }
        }
        assertThat(actual).hasSize(115).containsExactlyElementsOf(expected);
    }

    @Test
    void aFormatThatIsOneElement_isThatElement() {
        assertThat(TitleFormat.parse("FILE.EXT")).isEqualTo(new TitleFormat.Element(TitleElement.FILE_EXT));
    }

    @Test
    void theLongerElementWins_aWordInsideAnotherIsNoElement() {
        Map<TitleElement, String> values = Map.of(TitleElement.FILE, "song", TitleElement.FILE_EXT, "song.flac",
                TitleElement.EXT, "flac", TitleElement.TITLE, "Lucky");
        assertThat(TitleFormat.parse("FILE.EXT / FILE / EXT").text(values::get)).isEqualTo("song.flac / song / flac");
        assertThat(TitleFormat.parse("SUBTITLE TITLED").text(values::get)).isEqualTo("SUBTITLE TITLED");
    }

    @Test
    void aBlankValueIsNone() {
        assertThat(TitleFormat.parse("TRACKNUM. TITLE").text(Map.of(TitleElement.TRACKNUM, " ",
                TitleElement.TITLE, "Lucky")::get)).isEqualTo("Lucky");
    }
}
