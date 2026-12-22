package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.format.CueSheet;
import net.haraldkreuzer.jslimserver.core.format.FileFormats;
import net.haraldkreuzer.jslimserver.core.format.FileMetadata;
import net.haraldkreuzer.jslimserver.core.format.TrackTags;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumTags;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.PlaylistTrack;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.PlaylistTrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The tracks of a cue sheet (Perl: Slim::Formats::Playlists::CUE parse, read, processAnchor; Slim::Utils::Scanner::
 * Local for a cue sheet; Slim::Schema _newTrack for each of its tracks). The sheet is a playlist row (content type
 * cue), the audio files it plays are hidden rows (cur), each of its tracks is a track of the file with a start and an
 * end ("file#start-end" in seconds). A sheet is one album, found like that of a file (AlbumAssignment).
 */
@Component
public class CueImport {

    private static final Logger LOGGER = LoggerFactory.getLogger(CueImport.class);

    private static final String[] AUDIO_EXTENSIONS = {".flac", ".wav", ".wave", ".ape", ".wv"};

    /** Perl: CUE.pm parse, _mergeCommand — the commands of a sheet (REM DISCNUMBER 1) that are tags of its album */
    private static final Map<String, List<String>> ALBUM_COMMANDS = Map.ofEntries(
            Map.entry("ALBUM", List.of("TITLE")),
            Map.entry("ALBUMARTIST", List.of("PERFORMER")),
            Map.entry("ARTIST", List.of("PERFORMER")),
            Map.entry("COMPOSER", List.of("SONGWRITER")),
            Map.entry("GENRE", List.of("GENRE")),
            Map.entry("COMPILATION", List.of("COMPILATION")),
            Map.entry("DISC", List.of("DISC", "DISCNUMBER")),
            Map.entry("DISCC", List.of("DISCC", "DISCTOTAL", "TOTALDISCS")),
            Map.entry("REPLAYGAIN_ALBUM_GAIN", List.of("REPLAYGAIN_ALBUM_GAIN")),
            Map.entry("REPLAYGAIN_ALBUM_PEAK", List.of("REPLAYGAIN_ALBUM_PEAK")));

    /** Perl: CUE.pm parse, bug 2668 — what the audio file says, if the sheet does not */
    private static final List<String> FILE_TAGS = List.of("ALBUM", "ALBUMARTIST", "ARTIST", "YEAR", "GENRE", "DISC",
            "DISCC", "COMPILATION", "REPLAYGAIN_ALBUM_GAIN", "REPLAYGAIN_ALBUM_PEAK");

    private final TrackRepository tracks;
    private final PlaylistTrackRepository playlistTracks;
    private final AddedTimes addedTimes;
    private final LibraryCleanup cleanup;
    private final AlbumAssignment albumAssignment;
    private final ContributorService contributorService;
    private final LibraryEntries entries;
    private final SettingsStore settings;
    private final SortText sortText;

    public CueImport(TrackRepository tracks, PlaylistTrackRepository playlistTracks, LibraryCleanup cleanup,
                     AlbumAssignment albumAssignment, ContributorService contributorService, LibraryEntries entries,
                     SettingsStore settings, SortText sortText, AddedTimes addedTimes) {
        this.addedTimes = addedTimes;
        this.cleanup = cleanup;
        this.albumAssignment = albumAssignment;
        this.sortText = sortText;
        this.tracks = tracks;
        this.playlistTracks = playlistTracks;
        this.contributorService = contributorService;
        this.entries = entries;
        this.settings = settings;
    }

    /**
     * A cue sheet as read from disk, before anything is stored: the file's time and size, what the sheet (and, where it
     * says nothing, the first audio file) says about all its tracks, and the audio files it plays that are there.
     */
    public record Sheet(Path path, long mtime, long filesize, TrackTags tags, List<SheetFile> files) {
    }

    /** An audio file of the sheet: its FILE entry, where it is and its values */
    record SheetFile(CueSheet.File entry, Path path, AudioFile props) {

        String url() {
            return FileUrls.fileURLFromPath(path);
        }
    }

    /**
     * A track of the sheet, cut out of its file
     *
     * @param url     "file#start-end" in seconds (Perl: $track->{'URI'})
     * @param startMs where it starts
     * @param endMs   where it ends; null if neither a next track nor the length of the file tells
     * @param secs    how long it is, null without an end
     */
    private record Cut(SheetFile file, CueSheet.Track track, String url, long startMs, Long endMs, Double secs) {
    }

    /**
     * Perl: CUE.pm parse and read — the cue sheet and the audio files it plays read from disk, no database; empty if
     * it could not be read (it is read again next time).
     * <p>
     * Unlike Perl: a sheet that cannot be read changes nothing — a new one gets no row, a changed
     * one keeps its tracks. The LMS stores the row of a new one and drops the tracks of a changed one.
     */
    public Optional<Sheet> read(Path cuePath) {
        CueSheet sheet;
        long mtime, filesize;
        try {
            Optional<CueSheet> parsed = CueSheet.read(cuePath);
            if (parsed.isEmpty()) {
                LOGGER.warn("Could not process CUE file {}: not a valid cue sheet", cuePath.getFileName());
                return Optional.empty();
            }
            sheet = parsed.get();
            mtime = Files.getLastModifiedTime(cuePath).toMillis() / 1000;
            filesize = Files.size(cuePath);
        } catch (IOException e) {
            LOGGER.warn("Could not process CUE file {}: {}", cuePath.getFileName(), e.toString());
            return Optional.empty();
        }

        TrackTags.Builder tags = new TrackTags.Builder();
        ALBUM_COMMANDS.forEach((tag, commands) -> commands.stream().map(sheet::command).flatMap(Optional::stream)
                .filter(value -> !value.isBlank()).findFirst().ifPresent(value -> tags.add(tag, value.trim())));
        sheet.year().ifPresent(year -> tags.add("YEAR", String.valueOf(year)));
        if (!sheet.files().isEmpty()) {
            resolveAudioFile(cuePath, sheet.files().getFirst().name()).flatMap(this::readTags).ifPresent(file -> {
                for (String name : FILE_TAGS) {
                    if (!tags.has(name) && !file.allTrimmed(name).isEmpty()) tags.addAll(name, file.allTrimmed(name));
                }
            });
        }
        if (!tags.has("ALBUM")) tags.add("ALBUM", nameOf(cuePath));

        List<SheetFile> files = new ArrayList<>();
        for (CueSheet.File entry : sheet.files()) {
            Optional<Path> found = resolveAudioFile(cuePath, entry.name());
            if (found.isEmpty()) {
                LOGGER.warn("CUE referenced audio file not found: {} (cue: {})", entry.name(), cuePath.getFileName());
                continue;
            }
            files.add(new SheetFile(entry, found.get(), audioFile(found.get())));
        }
        return Optional.of(new Sheet(cuePath, mtime, filesize, tags.build(), files));
    }

    /**
     * Perl: the cue sheet stored in the library — its playlist row, the rows of its audio files, its tracks. No error
     * is caught here: a failure rolls the whole sheet back (TrackImport.importCueFile).
     *
     * @param run the scan: the name of its contributor of the compilations
     */
    public void store(Sheet read, ScanRun run) {
        // Perl: Slim::Utils::Scanner::Local new — a cue sheet is a playlist: one track row with content type
        // 'cue', its tracks are listed in playlist_track (Slim::Schema::Playlist setTracks)
        Track playlist = playlistRow(read, run);
        // the sheet as it was read last (Perl: Local::changed — a changed sheet is deleted, then read anew)
        List<String> before = playlistTracks.findByPlaylistOrderByPosition(playlist).stream()
                .map(PlaylistTrack::getTrack).toList();

        // Perl: CUE.pm read — set the content type on the base file to hide it from listings
        Map<String, SheetFile> played = new LinkedHashMap<>();
        for (SheetFile file : read.files()) played.putIfAbsent(file.url(), file);
        played.values().forEach(file -> baseRow(file, run));

        List<Cut> cuts = read.files().stream().flatMap(file -> cuts(file).stream()).toList();
        if (!cuts.isEmpty()) {
            AlbumTags albumTags = albumTags(read.tags());
            Album album = album(cuts.getFirst(), read.tags(), albumTags, run);
            for (Cut cut : cuts) store(cut, read.tags(), albumTags, album, run);
        }
        Set<String> items = new LinkedHashSet<>();
        for (Cut cut : cuts) items.add(cut.url());
        listTracks(playlist, items);

        // What the sheet no longer has goes: its old tracks, and other tracks of the files it plays (Perl: Remove
        // entries from other sources. This cuesheet takes precedence.). Unlike Perl, which deletes all of them and
        // creates the tracks anew, a track whose url stays keeps its row and id.
        Set<String> gone = new LinkedHashSet<>(before);
        for (String url : played.keySet()) {
            for (Track other : tracks.findByUrlStartingWith(url + "#")) gone.add(other.getUrl());
        }
        gone.removeAll(items);
        cleanup.deleteTracks(gone);
        // the audio files it played and plays no more
        Set<String> notPlayed = LibraryCleanup.audioFilesOf(before);
        notPlayed.removeAll(played.keySet());
        cleanup.releaseAudioFiles(notPlayed);
        LOGGER.info("CUE processed: {} ({} tracks)", read.path().getFileName(), items.size());
    }

    /** The tracks of a file of the sheet: each ends where the next one starts, the last one with the file */
    private static List<Cut> cuts(SheetFile file) {
        List<CueSheet.Track> entries = file.entry().tracks();
        Long length = file.props().durationMs() > 0 ? file.props().durationMs() : null;
        List<Cut> cuts = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            CueSheet.Track entry = entries.get(i);
            int start = startFrame(entry).orElse(0);
            Optional<Integer> end = i + 1 < entries.size() ? startFrame(entries.get(i + 1)) : Optional.empty();
            Long endMs = end.map(CueImport::milliseconds).orElse(length);
            // Perl: CUE.pm — ($min * 60) + $sec + ($frm / 75), kept as exact seconds
            String from = anchorSeconds(start / 75.0);
            String to = end.map(frame -> frame / 75.0).or(() -> Optional.ofNullable(length).map(ms -> ms / 1000.0))
                    .map(CueImport::anchorSeconds).orElse("");
            // Perl: CUE.pm processAnchor — ($start, $end) = isFragment($URI), SECS = $end - $start, i.e. computed
            // from the numbers as written into the URL (15 significant digits)
            Double secs = to.isEmpty() ? null : Double.valueOf(Double.parseDouble(to) - Double.parseDouble(from));
            cuts.add(new Cut(file, entry, file.url() + "#" + from + "-" + to, milliseconds(start), endMs, secs));
        }
        return cuts;
    }

    /** INDEX 01, without it INDEX 00, in CD frames (75 per second) */
    private static Optional<Integer> startFrame(CueSheet.Track track) {
        return track.start().or(track::pregap);
    }

    private static long milliseconds(int frames) {
        return frames * 1000L / 75L;
    }

    private static AlbumTags albumTags(TrackTags tags) {
        return new AlbumTags(TrackImport.compilation(tags.first("COMPILATION").orElse(null)),
                DiscNumbers.of(tags).discs(), null, null,
                TrackImport.gainValue(tags.first("REPLAYGAIN_ALBUM_GAIN").orElse(null)),
                TrackImport.gainValue(tags.first("REPLAYGAIN_ALBUM_PEAK").orElse(null)));
    }

    /** The album of the sheet: that of its first track */
    private Album album(Cut first, TrackTags tags, AlbumTags albumTags, ScanRun run) {
        Map<String, List<Contributor>> contributors = contributors(first, tags, albumTags);
        Album current = tracks.findByUrl(first.url()).map(Track::getAlbum).orElse(null);
        return albumAssignment.assign(new AlbumAssignment.Input(String.join(" / ", tags.all("ALBUM")),
                DiscNumbers.of(tags).disc(), albumTags, ContributorService.albumArtist(contributors),
                ContributorService.trackPrimaryArtist(contributors), first.url(), first.track().number()),
                current, run);
    }

    /**
     * Perl: CUE.pm — the PERFORMER of a track is its ARTIST and TRACKARTIST, the SONGWRITER its COMPOSER; what the
     * track does not say the sheet does.
     */
    // TODO Perl Bug 18110: ARTISTSORT/ALBUMARTISTSORT of the sheet
    private Map<String, List<Contributor>> contributors(Cut cut, TrackTags sheet, AlbumTags albumTags) {
        TrackTags.Builder tags = new TrackTags.Builder();
        cut.track().command("PERFORMER").ifPresent(performer -> tags.add("ARTIST", performer)
                .add("TRACKARTIST", performer));
        cut.track().command("SONGWRITER").ifPresent(songwriter -> tags.add("COMPOSER", songwriter));
        sheet.values().forEach((name, values) -> {
            if (!tags.has(name)) tags.addAll(name, values);
        });
        return contributorService.mergeAndCreateContributors(tags.build(), albumTags.compilation());
    }

    /** Perl: Slim::Schema::_newTrack for a track of the sheet */
    private void store(Cut cut, TrackTags tags, AlbumTags albumTags, Album album, ScanRun run) {
        AudioFile props = cut.file().props();
        Track track = row(cut.url(), text(cut.track().command("TITLE").orElse(null), "Track " + cut.track().number()),
                cut.file().path(), props.mtime(), run);
        track.setTracknum(cut.track().number());
        track.setDisc(DiscNumbers.of(tags).disc());
        track.setAlbumTags(albumTags);
        track.setAlbum(album);
        // Perl: the REM REPLAYGAIN_TRACK_GAIN of the track
        track.setReplayGain(TrackImport.gainValue(cut.track().command("REPLAYGAIN_TRACK_GAIN").orElse(null)));
        track.setAudio(true);
        track.setCueTrack(true);
        track.setStartOffset(cut.startMs());
        track.setEndOffset(cut.endMs());
        track.setSecs(cut.secs());
        // Perl: CUE.pm parseCUE — CONTENT_TYPE as the audio file's tags name it; LOSSLESS and the other columns of
        // the base file
        track.setContent_type(props.kind().contentType());
        audioValues(track, props);
        // Perl: Bug 3759 — undef years become 0
        track.setYear(TrackImport.wholeNumber(tags.first("YEAR").orElse(null)).orElse(0));
        TrackImport.setGenres(track, entries.genres(tags.all("GENRE")));
        Map<String, List<Contributor>> contributors = contributors(cut, tags, albumTags);
        track.setPrimaryArtist(ContributorService.trackPrimaryArtist(contributors));
        contributorService.createContributorRoleRelationships(contributors, tracks.save(track));
    }

    /** Perl: $playlist->setTracks(\@items) — playlist_track rows in cue sheet order */
    private void listTracks(Track playlist, Set<String> items) {
        playlistTracks.deleteByPlaylist(playlist);
        int position = 0;
        for (String item : items) {
            PlaylistTrack row = new PlaylistTrack();
            row.setPlaylist(playlist);
            row.setPosition(position++);
            row.setTrack(item);
            playlistTracks.save(row);
        }
    }

    // =================================================================================================================

    /** The track with this URL, or a new one, with its title, the time of its file and the time of this scan */
    private Track row(String url, String title, Path file, long fileTime, ScanRun run) {
        Track track = tracks.findByUrl(url).orElseGet(Track::new);
        long now = System.currentTimeMillis() / 1000;
        track.setUrl(url);
        track.setTitle(title);
        track.setTitlesort(sortText.ignoreCaseArticles(title));
        track.setTitlesearch(SortText.ignoreCase(title, true));
        track.setRemote(false);
        track.setTimestamp(fileTime);
        track.setAddedTime(addedTimes.of(track, file, run));
        track.setUpdatedTime(now);
        return track;
    }

    /** Perl: the base file's columns, which its tracks take */
    private static void audioValues(Track track, AudioFile props) {
        track.setLossless(props.kind().lossless());
        track.setFilesize(props.filesize());
        track.setBitrate(props.bitrate());
        track.setSamplerate(props.samplerate());
        track.setSamplesize(props.samplesize());
        track.setChannels(props.channels());
        track.setVbrScale(props.vbr());
    }

    /**
     * Perl: Slim::Schema->updateOrCreate({ url => $cueUrl, playlist => 1 }) — the cue sheet as playlist row (content
     * type 'cue', no audio). The title is the file name without extension, as LMS shows it.
     */
    private Track playlistRow(Sheet read, ScanRun run) {
        Track playlist = row(FileUrls.fileURLFromPath(read.path()), nameOf(read.path()), read.path(), read.mtime(), run);
        playlist.setContent_type("cue");
        playlist.setFilesize(read.filesize());
        return tracks.save(playlist);
    }

    /**
     * Perl: CUE.pm read — Slim::Schema->updateOrCreate({ url => $file, attributes => { CONTENT_TYPE => 'cur', AUDIO =>
     * 0 } }): the audio file the sheet plays, hidden from listings, carries the base data of the file. A file that was
     * a track of its own before gets a new row: unlike Perl, which keeps its album, contributors, genres and comments,
     * so the hidden file is listed under its old album and leaves the album empty when it goes.
     */
    private void baseRow(SheetFile file, ScanRun run) {
        if (tracks.findByUrl(file.url()).filter(track -> !"cur".equals(track.getContent_type())).isPresent()) {
            cleanup.deleteTracks(List.of(file.url()));
        }
        AudioFile props = file.props();
        Track base = row(file.url(), nameOf(file.path()), file.path(), props.mtime(), run);
        base.setContent_type("cur");
        base.setAudio(false);
        // Perl: Bug 3759 — undef years become 0
        base.setYear(0);
        base.setSecs(props.durationMs() > 0 ? props.durationMs() / 1000.0 : null);
        audioValues(base, props);
        tracks.save(base);
    }

    /** The values of the audio file the tracks take (Perl: the base file's columns) */
    record AudioFile(FileKind kind, long durationMs, long filesize, long mtime, float bitrate, int samplerate,
                     Integer samplesize, Integer channels, String vbr) {
    }

    private AudioFile audioFile(Path audioFile) {
        long filesize = 0, mtime = 0;
        try {
            filesize = Files.size(audioFile);
            mtime = Files.getLastModifiedTime(audioFile).toMillis() / 1000;
        } catch (IOException e) {
            LOGGER.debug("Could not stat {}: {}", audioFile, e.toString());
        }
        // Perl: Slim::Formats->readTags of the file the sheet plays
        Optional<FileMetadata> metadata = FileFormats.read(audioFile, contentType(audioFile), options());
        FileKind kind = FileKind.of(contentType(audioFile), metadata.map(FileMetadata::tags));
        if (metadata.isEmpty()) return new AudioFile(kind, 0, filesize, mtime, 0f, 44100, null, null, null);
        FileMetadata.Audio a = metadata.get().audio();
        return new AudioFile(kind, a.songLengthMs(), filesize, mtime, a.bitrate(), a.samplerate(),
                a.samplesize().orElse(null), a.channels().orElse(null),
                a.vbrScale().map(String::valueOf).orElse(null));
    }

    /**
     * Perl: Slim::Formats->readTags($filename) — the tags CUE.pm takes from the audio file; TPE2 counts as ALBUMARTIST
     * only with useTPE2AsAlbumArtist (the format named it already)
     */
    private Optional<TrackTags> readTags(Path audioFile) {
        return FileFormats.read(audioFile, contentType(audioFile), options()).map(FileMetadata::tags);
    }

    private FileFormats.Options options() {
        return new FileFormats.Options(settings.get(LibrarySettings.AREA).library().tpe2AsAlbumArtist());
    }

    /** The audio file of a FILE line: as named, with one of the known extensions, or any audio file beside it */
    private static Optional<Path> resolveAudioFile(Path cuePath, String referencedFile) {
        Path dir = cuePath.getParent();
        if (dir == null) return Optional.empty();
        Path candidate = dir.resolve(referencedFile);
        if (Files.exists(candidate)) return Optional.of(candidate);
        String baseName = referencedFile.replaceAll("\\.[^.]+$", "");
        for (String ext : AUDIO_EXTENSIONS) {
            candidate = dir.resolve(baseName + ext);
            if (Files.exists(candidate)) return Optional.of(candidate);
        }
        for (String ext : AUDIO_EXTENSIONS) {
            try (var stream = Files.list(dir)) {
                Optional<Path> any = stream.filter(p -> p.getFileName().toString().toLowerCase().endsWith(ext))
                        .findFirst();
                if (any.isPresent()) return any;
            } catch (IOException ignored) {
                // next extension
            }
        }
        return Optional.empty();
    }

    /**
     * The seconds as the anchor of a CUE track's URL writes them ("file#12.5-201.08"): 15 significant digits, without
     * a trailing zero (Perl: the number as a string, %.15g)
     */
    static String anchorSeconds(double value) {
        if (value == 0) return "0";
        return new BigDecimal(value).round(new MathContext(15)).stripTrailingZeros().toPlainString();
    }

    /** The name of the file without its suffix */
    private static String nameOf(Path file) {
        return file.getFileName().toString().replaceAll("\\.[^.]+$", "");
    }

    private static String text(String value, String fallback) {
        return value != null && !value.isBlank() ? value.trim() : fallback;
    }

    /** Perl: Slim::Music::Info::typeFromPath (types.conf) — of a file, so by its suffix */
    private static String contentType(Path audioFile) {
        return ContentTypes.typeFromSuffix(audioFile.getFileName().toString());
    }
}
