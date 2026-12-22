package net.haraldkreuzer.jslimserver.core.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Cue sheets as Perl reads them (Perl: Slim::Formats::Playlists::CUE parse, the line loop) */
class CueSheetTest {

    @TempDir
    Path folder;

    private static final List<String> SHEET = List.of(
            "﻿REM GENRE Indie Rock",
            "REM DATE 2004",
            "REM COMPILATION yes",
            "PERFORMER \"Kasabian\"",
            "TITLE \"Empire\" junk",
            "TITLE \"second title is ignored\"",
            "FILE \"Kasabian - Empire.wav\" WAVE",
            "  TRACK 01 AUDIO",
            "    TITLE \"Empire\"",
            "    PERFORMER \"Kasabian\"",
            "    INDEX 01 00:00:00",
            "  TRACK 02 AUDIO",
            "    TITLE \"Shoot the Runner\"",
            "    INDEX 00 03:52:10",
            "    INDEX 01 03:53:20",
            "  TRACK 03 MODE1/2352",
            "    TITLE \"data\"",
            "    INDEX 01 07:00:00",
            "FILE second.flac WAVE",
            "  TRACK 04 AUDIO",
            "    SONGWRITER \"Someone\"",
            "    INDEX 01 00:00:00",
            "    REM END 01:02:03");

    @Test
    void theAlbumsCommands_theFirstWins() {
        CueSheet sheet = CueSheet.parse(SHEET).orElseThrow();
        assertThat(sheet.command("TITLE")).contains("Empire");
        assertThat(sheet.command("PERFORMER")).contains("Kasabian");
        assertThat(sheet.command("GENRE")).contains("Indie Rock");
        assertThat(sheet.command("COMPILATION")).contains("1");
        assertThat(sheet.year()).contains(2004);
    }

    @Test
    void theFilesWithTheirAudioTracks() {
        CueSheet sheet = CueSheet.parse(SHEET).orElseThrow();
        assertThat(sheet.files()).extracting(CueSheet.File::name).containsExactly("Kasabian - Empire.wav", "second.flac");
        List<CueSheet.Track> tracks = sheet.files().getFirst().tracks();
        // the data track is left out
        assertThat(tracks).extracting(CueSheet.Track::number).containsExactly(1, 2);
        assertThat(tracks.get(1).command("TITLE")).contains("Shoot the Runner");
        assertThat(tracks.get(1).start()).contains((3 * 60 + 53) * 75 + 20);
        assertThat(tracks.get(1).pregap()).contains((3 * 60 + 52) * 75 + 10);
        CueSheet.Track fourth = sheet.files().get(1).tracks().getFirst();
        assertThat(fourth.command("SONGWRITER")).contains("Someone");
        assertThat(fourth.end()).contains("01:02:03");
    }

    @Test
    void anIndex01AfterFileBeforeTrack_isNoValidSheet() {
        assertThat(CueSheet.parse(List.of("FILE \"a.wav\" WAVE", "TRACK 01 AUDIO", "FILE \"b.wav\" WAVE",
                "INDEX 01 00:00:00"))).isEmpty();
        assertThat(CueSheet.parse(List.of())).isEmpty();
    }

    @Test
    void eachLineUtf8IfItIs_elseWindows1252() throws IOException {
        Path file = folder.resolve("x.cue");
        byte[] utf8 = "TITLE \"Café\"\r\n".getBytes(StandardCharsets.UTF_8);
        byte[] cp1252 = "PERFORMER \"Motörhead\"\r\n".getBytes(Charset.forName("windows-1252"));
        Files.write(file, concat(utf8, cp1252));
        CueSheet sheet = CueSheet.read(file).orElseThrow();
        assertThat(sheet.command("TITLE")).contains("Café");
        assertThat(sheet.command("PERFORMER")).contains("Motörhead");
    }

    @Test
    void removeQuotes_asPerl() {
        assertThat(CueSheet.removeQuotes("\"a\" b \"c\"")).isEqualTo("a");
        assertThat(CueSheet.removeQuotes("plain words")).isEqualTo("plain words");
        assertThat(Optional.of(CueSheet.removeQuotes("\"\""))).contains("");
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] all = new byte[a.length + b.length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }
}
