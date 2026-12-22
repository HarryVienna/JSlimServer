package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A cue sheet as Perl reads its lines (Perl: Slim::Formats::Playlists::CUE parse, the line loop): the commands of the
 * album and of each audio track, REM commands as commands, the first value of a command wins (_addCommand), quotes
 * removed (_removeQuotes); the files with their tracks. What a command means for the library is the scanner's.
 *
 * @param commands the album's commands, e.g. TITLE, PERFORMER, SONGWRITER, DATE, GENRE, COMPILATION
 * @param files    the files in their order, each with its audio tracks
 */
public record CueSheet(Map<String, String> commands, List<File> files) {

    public CueSheet {
        commands = Collections.unmodifiableMap(new LinkedHashMap<>(commands));
        files = List.copyOf(files);
    }

    /** A FILE of the sheet and the audio tracks that follow it */
    public record File(String name, List<Track> tracks) {

        public File {
            tracks = List.copyOf(tracks);
        }
    }

    /**
     * An audio track (Perl: $tracks->{$n}).
     *
     * @param number   the TRACK number
     * @param commands its commands, e.g. TITLE, PERFORMER, SONGWRITER
     * @param start    INDEX 01 in CD frames (75 per second); empty without
     * @param pregap   INDEX 00 in CD frames; empty without
     * @param end      REM END, as written (MM:SS:FF or seconds); empty without
     */
    public record Track(int number, Map<String, String> commands, Optional<Integer> start, Optional<Integer> pregap,
                        Optional<String> end) {

        public Track {
            commands = Collections.unmodifiableMap(new LinkedHashMap<>(commands));
        }

        public Optional<String> command(String name) {
            return Optional.ofNullable(commands.get(name));
        }
    }

    /** Perl: %standardCueCommands minus %refusedCueCommands */
    private static final Set<String> COMMANDS = Set.of("CATALOG", "FILE", "INDEX", "ISRC", "PERFORMER", "REM",
            "SONGWRITER", "TITLE", "TRACK");
    /** Perl: %refusedRemCommands and %refusedCueCommands */
    private static final Set<String> REFUSED_REM = Set.of("ALBUM", "AUDIO", "CONTENT_TYPE", "DRM", "FILE", "FILENAME",
            "FILESIZE", "INDEX", "LOSSLESS", "OFFSET", "SECS", "SIZE", "START", "TIMESTAMP", "TITLESORT", "TRACK", "URI",
            "VIRTUAL", "CDTEXTFILE", "FLAGS", "PREGAP", "POSTGAP");

    private static final Pattern COMMAND = Pattern.compile("^\\s*(\\S+)\\s+(.*)");
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    public Optional<String> command(String name) {
        return Optional.ofNullable(commands.get(name));
    }

    /** Perl: CUE.pm read — the lines of the file, each decoded as UTF-8 if it is, else as Windows-1252 */
    public static Optional<CueSheet> read(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        List<String> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= bytes.length; i++) {
            if (i == bytes.length || bytes[i] == '\n') {
                int end = i;
                if (end > start && bytes[end - 1] == '\r') end--;
                lines.add(decode(bytes, start, end - start));
                start = i + 1;
            }
        }
        return parse(lines);
    }

    /** Perl: CUE.pm parse, the line loop — empty for an empty or invalid sheet */
    public static Optional<CueSheet> parse(List<String> lines) {
        if (lines.isEmpty()) return Optional.empty();
        Map<String, String> album = new LinkedHashMap<>();
        Map<Integer, TrackBuilder> tracks = new LinkedHashMap<>();
        List<String> fileOrder = new ArrayList<>();
        String filename = null;
        TrackBuilder current = null;
        boolean inAlbum = true;
        boolean fileHasChanged = false;
        boolean first = true;
        for (String raw : lines) {
            String line = raw;
            // Bug 11289, strip BOM from first line
            if (first && !line.isEmpty() && line.charAt(0) == '﻿') line = line.substring(1);
            first = false;
            // strip whitespace from end
            line = line.stripTrailing();
            Matcher m = COMMAND.matcher(line);
            if (!m.find()) continue;
            String command = m.group(1);
            String value = m.group(2);
            if (!COMMANDS.contains(command)) continue;
            switch (command) {
                case "TRACK" -> {
                    inAlbum = false;
                    fileHasChanged = false;
                    // Skipping non audio tracks
                    Matcher t = Pattern.compile("^(\\d+)\\s+AUDIO", Pattern.CASE_INSENSITIVE).matcher(value);
                    if (t.find() && filename != null) {
                        int number = Integer.parseInt(t.group(1));
                        current = tracks.computeIfAbsent(number, TrackBuilder::new);
                        current.file = filename;
                    } else if (value.matches("^(\\d+)\\s+.*")) {
                        current = null;
                    }
                }
                case "INDEX" -> {
                    if (current == null) continue;
                    Matcher i = Pattern.compile("^(\\d\\d)\\s+(\\d+):(\\d+):(\\d+)").matcher(value);
                    if (!i.find()) continue;
                    int frames = (Integer.parseInt(i.group(2)) * 60 + Integer.parseInt(i.group(3))) * 75
                            + Integer.parseInt(i.group(4));
                    if (i.group(1).equals("00")) {
                        current.pregap = frames;
                    } else if (i.group(1).equals("01")) {
                        // Found INDEX 01 after FILE but before TRACK: non-compliant CUE, skipped
                        if (fileHasChanged) return Optional.empty();
                        current.start = frames;
                    }
                }
                case "REM" -> {
                    String remCommand = null, remValue = null;
                    Matcher quoted = Pattern.compile("^\"(.*)\"").matcher(value);
                    Matcher rem = COMMAND.matcher(value);
                    if (quoted.find()) {
                        remValue = quoted.group(1);
                    } else if (rem.find()) {
                        remCommand = rem.group(1);
                        remValue = rem.group(2);
                    }
                    if (remCommand == null || REFUSED_REM.contains(remCommand)) continue;
                    if (remCommand.equals("END")) {
                        if (current != null) current.end = remValue;
                    } else if (remCommand.equals("REPLAYGAIN_ALBUM_GAIN") || remCommand.equals("REPLAYGAIN_TRACK_GAIN")) {
                        Matcher gain = Pattern.compile("^\"?(.*)dB", Pattern.CASE_INSENSITIVE).matcher(remValue);
                        if (gain.find()) add(album, current, inAlbum, remCommand, gain.group(1));
                    } else if (remCommand.equals("COMPILATION")) {
                        if (remValue.matches("(?i)^(?:1|yes|y|true)$")) add(album, current, inAlbum, remCommand, "1");
                        else if (remValue.matches("(?i)^(?:0|no|n|false)$")) {
                            add(album, current, inAlbum, remCommand, "0");
                        }
                    } else {
                        add(album, current, inAlbum, remCommand, removeQuotes(remValue));
                    }
                }
                case "FILE" -> {
                    Matcher quoted = Pattern.compile("^\"(.*)\"").matcher(value);
                    Matcher plain = Pattern.compile("^\"?(\\S+)\"?").matcher(value);
                    if (quoted.find()) filename = quoted.group(1);
                    else if (plain.find()) filename = plain.group(1);
                    else continue;
                    fileHasChanged = true;
                    if (!fileOrder.contains(filename)) fileOrder.add(filename);
                }
                default -> add(album, current, inAlbum, command, removeQuotes(value));
            }
        }
        List<File> files = new ArrayList<>();
        for (String name : fileOrder) {
            List<Track> fileTracks = tracks.values().stream().filter(t -> name.equals(t.file))
                    .sorted(Comparator.comparingInt(t -> t.number)).map(TrackBuilder::build).toList();
            files.add(new File(name, fileTracks));
        }
        return Optional.of(new CueSheet(album, files));
    }

    /** Perl: _addCommand — to the album before the first TRACK, else to the current audio track; the first wins */
    private static void add(Map<String, String> album, TrackBuilder current, boolean inAlbum, String command,
                            String value) {
        if (inAlbum) album.putIfAbsent(command, value);
        else if (current != null) current.commands.putIfAbsent(command, value);
    }

    /** Perl: _removeQuotes — s/^\"(.*?)\".* /$1/ */
    static String removeQuotes(String value) {
        Matcher m = Pattern.compile("^\"(.*?)\".*", Pattern.DOTALL).matcher(value);
        return m.matches() ? m.group(1) : value;
    }

    /** The first four digits of REM DATE or YEAR (EAC writes DATE) */
    public Optional<Integer> year() {
        String date = commands.getOrDefault("YEAR", commands.get("DATE"));
        if (date == null) return Optional.empty();
        Matcher m = Pattern.compile("(\\d{4})").matcher(date);
        return m.find() ? Optional.of(Integer.parseInt(m.group(1))) : Optional.empty();
    }

    private static String decode(byte[] bytes, int offset, int length) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, length))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, offset, length, WINDOWS_1252);
        }
    }

    private static final class TrackBuilder {
        final int number;
        final Map<String, String> commands = new LinkedHashMap<>();
        String file;
        Integer start, pregap;
        String end;

        TrackBuilder(int number) {
            this.number = number;
        }

        Track build() {
            return new Track(number, commands, Optional.ofNullable(start), Optional.ofNullable(pregap),
                    Optional.ofNullable(end));
        }
    }
}
