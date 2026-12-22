package net.haraldkreuzer.jslimserver.core.playlist;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The M3U format (Perl: Slim::Formats::Playlists::M3U read, write) */
class M3uFormatTest {

    private static List<M3uFormat.Entry> read(String text) {
        return M3uFormat.read(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    @Test
    void theEntries_withWhatExtinfAndExturlSay() {
        List<M3uFormat.Entry> entries = read("\uFEFF#CURTRACK 2\r\n#EXTM3U\r\n"
                + "#EXTINF:215,<Placebo> - <Meds> - <Drag>\r\nmusic/03 Drag.flac\r\n"
                + "#EXTINF:-1,Radio\nhttp://radio/stream\n"
                + "#EXTURL:file:///C:/m/a.flac\n  C:\\m\\a.flac  \n\n");
        assertThat(entries).hasSize(3);
        assertThat(entries.get(0)).isEqualTo(new M3uFormat.Entry("music/03 Drag.flac", Optional.empty(),
                Optional.of("Drag"), Optional.of("Placebo"), Optional.of("Meds"), Optional.of("215")));
        assertThat(entries.get(1).title()).contains("Radio");
        assertThat(entries.get(1).secs()).contains("-1");
        assertThat(entries.get(2).location()).isEqualTo("C:\\m\\a.flac");
        assertThat(entries.get(2).url()).contains("file:///C:/m/a.flac");
        assertThat(entries.get(2).title()).isEmpty();
    }

    @Test
    void anHtmlPageEndsTheList_entitiesInComments() {
        List<M3uFormat.Entry> entries = read("#EXTINF:10,Rock &amp; Roll\na.mp3\n<html>\nb.mp3\n");
        assertThat(entries).extracting(M3uFormat.Entry::location).containsExactly("a.mp3");
        assertThat(entries.getFirst().title()).contains("Rock & Roll");
    }

    @Test
    void curTrack_ofTheFirstLine_evenAfterABom() {
        assertThat(M3uFormat.curTrack("#CURTRACK 3")).isEqualTo(3);
        assertThat(M3uFormat.curTrack("ï»¿#CURTRACK 12")).isEqualTo(12);
        assertThat(M3uFormat.curTrack("#EXTM3U")).isZero();
    }

    @Test
    void withCurTrack_replacesOnlyTheNumber_lineEndsOfTheOs() {
        String nl = System.lineSeparator();
        assertThat(M3uFormat.withCurTrack("#CURTRACK 0\r\n#EXTM3U\nfile:///a.flac\n", 2))
                .isEqualTo("#CURTRACK 2" + nl + "#EXTM3U" + nl + "file:///a.flac" + nl);
        assertThat(M3uFormat.withCurTrack("#EXTM3U\na.flac", 2)).isEqualTo("#EXTM3U" + nl + "a.flac");
    }

    @Test
    void writing_curTrack_titles_andLinesWithoutATrack() {
        String text = M3uFormat.write(List.of(
                new M3uFormat.Item("file:///m/a.flac", "/m/a.flac", "Song", 215.7),
                new M3uFormat.Item("file:///m/b.flac", "/m/b.flac", null, null),
                M3uFormat.Item.line("http://radio/stream")), true, Optional.of(1));
        assertThat(text).isEqualTo("#CURTRACK 1\n#EXTM3U\n#EXTURL:file:///m/a.flac\n#EXTINF:215,Song\n/m/a.flac\n"
                + "#EXTURL:file:///m/b.flac\n/m/b.flac\nhttp://radio/stream\n");
    }
}
