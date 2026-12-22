package net.haraldkreuzer.jslimserver.core.library.scan;

import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.format.FileFormats;
import net.haraldkreuzer.jslimserver.core.format.FileMetadata;
import net.haraldkreuzer.jslimserver.core.format.TrackTags;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.library.SortText;
import net.haraldkreuzer.jslimserver.core.library.entity.AlbumTags;
import net.haraldkreuzer.jslimserver.core.library.entity.Comment;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.Genre;
import net.haraldkreuzer.jslimserver.core.library.entity.ScannedFile;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.CommentRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.PlaylistTrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ScannedFileRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A scanned file stored in the library: its tags and audio values (read by core.format), its contributors and roles,
 * genres, work, album and comments (Perl: Slim::Schema _newTrack / _changedTrack, _preCheckAttributes,
 * _postCheckAttributes, _mergeAndCreateContributors, _createComments; Slim::Utils::Scanner::Local new/changed). Each
 * file in a transaction of its own; scanned_files remembers its time and size.
 */
@Component
public class TrackImport {

    private static final Logger LOGGER = LoggerFactory.getLogger(TrackImport.class);
    private static final Pattern COMPILATION_ON = Pattern.compile("(?i)1|yes|true");
    private static final Pattern COMPILATION_OFF = Pattern.compile("(?i)0|no|false");

    private final TrackRepository tracks;
    private final ScannedFileRepository scannedFiles;
    private final AddedTimes addedTimes;
    private final CommentRepository comments;
    private final ContributorService contributorService;
    private final AlbumAssignment albumAssignment;
    private final LibraryEntries entries;
    private final CueImport cueImport;
    private final PlaylistTrackRepository playlistTracks;
    private final SettingsStore settings;
    private final SortText sortText;

    public TrackImport(TrackRepository tracks, ScannedFileRepository scannedFiles, CommentRepository comments,
                       ContributorService contributorService, AlbumAssignment albumAssignment, LibraryEntries entries,
                       CueImport cueImport, PlaylistTrackRepository playlistTracks, SettingsStore settings,
                       SortText sortText, AddedTimes addedTimes) {
        this.addedTimes = addedTimes;
        this.playlistTracks = playlistTracks;
        this.sortText = sortText;
        this.tracks = tracks;
        this.scannedFiles = scannedFiles;
        this.comments = comments;
        this.contributorService = contributorService;
        this.albumAssignment = albumAssignment;
        this.entries = entries;
        this.cueImport = cueImport;
        this.settings = settings;
    }

    /** The file as it was read last: same time (or older) and size (scanned_files) */
    public boolean unchanged(Path path, BasicFileAttributes attrs) {
        return scannedFiles.findByUrl(FileUrls.fileURLFromPath(path))
                .filter(sf -> sf.getTimestamp() != null && attrs.lastModifiedTime().toMillis() / 1000 <= sf.getTimestamp()
                        && sf.getFilesize() != null && attrs.size() == sf.getFilesize())
                .isPresent();
    }

    /**
     * Perl: Slim::Utils::Scanner::Local new/changed — the file read into the library; the track, or empty if the file
     * is as it was read last. A failure rolls the file back whole (the scanner skips it; it is read again next time).
     *
     * @param run the scan: its contributor of the compilations
     */
    @Transactional
    public Optional<Track> importFile(Path path, BasicFileAttributes attrs, ScanRun run) {
        if (unchanged(path, attrs)) return Optional.empty();
        Track track = store(path, attrs, run);
        remember(FileUrls.fileURLFromPath(path), attrs.lastModifiedTime().toMillis() / 1000, attrs.size());
        return Optional.of(track);
    }

    /**
     * Perl: Slim::Formats::Playlists::CUE through the scanner — a cue sheet read into the library: its playlist row,
     * the rows of the audio files it plays (cur), its tracks. One that cannot be read is left as it is and read again
     * next time; a failure while storing rolls the sheet back whole.
     */
    @Transactional
    public void importCueFile(Path cuePath, BasicFileAttributes attrs, ScanRun run) {
        Optional<CueImport.Sheet> sheet = cueImport.read(cuePath);
        if (sheet.isEmpty()) return;
        cueImport.store(sheet.get(), run);
        remember(FileUrls.fileURLFromPath(cuePath), attrs.lastModifiedTime().toMillis() / 1000, attrs.size());
        // the audio files it plays as they were read for its tracks (Perl compares them with their cur rows)
        for (CueImport.SheetFile file : sheet.get().files()) {
            remember(FileUrls.fileURLFromPath(file.path()), file.props().mtime(), file.props().filesize());
        }
    }

    /**
     * Perl: Local::new — "make sure this track has not already been entered due to being referenced in a cue sheet":
     * the file is played by a cue sheet (its row has the content type cur), so it is no track of its own
     */
    public boolean playedByCueSheet(Path path) {
        return tracks.findByUrl(FileUrls.fileURLFromPath(path)).filter(t -> "cur".equals(t.getContent_type()))
                .isPresent();
    }

    /** The cue sheets that play the audio file: their tracks are "file#start-end" */
    public List<Path> cueSheetsPlaying(Path path) {
        String pattern = LibraryCleanup.like(FileUrls.fileURLFromPath(path)) + "#%";
        return playlistTracks.findCueSheetUrlsWithTrackLike(pattern).stream().map(FileUrls::pathFromFileURL).toList();
    }

    /** scanned_files: the time and size the file was read with */
    private void remember(String url, long timestamp, long filesize) {
        ScannedFile sf = scannedFiles.findByUrl(url).orElseGet(ScannedFile::new);
        sf.setUrl(url);
        sf.setTimestamp(timestamp);
        sf.setFilesize(filesize);
        scannedFiles.save(sf);
    }

    /**
     * Perl: _newTrack / _changedTrack. Every value is set from what the file says now, so nothing stays of what it said
     * before. Unlike Perl: _changedTrack leaves the values the tags no longer have, and adds the comments again.
     * <p>
     * A file that cannot be read says nothing: the title is its name, the artist NO_ARTIST, the album "No Album", the
     * genre NO_GENRE (Perl: readTags returns no tags).
     */
    private Track store(Path path, BasicFileAttributes attrs, ScanRun run) {
        String fileName = path.getFileName().toString().toLowerCase(Locale.ROOT);
        // Perl: Slim::Music::Info::typeFromPath (types.conf) — of a file, so by its suffix
        String contentType = ContentTypes.typeFromSuffix(fileName);
        // Perl: Slim::Formats->readTags — the tags under Perl's names, the audio values, the cover size
        Optional<FileMetadata> read = FileFormats.read(path, contentType,
                new FileFormats.Options(settings.get(LibrarySettings.AREA).library().tpe2AsAlbumArtist()));
        if (read.isEmpty()) {
            LOGGER.warn("Could not read tags from {}: storing it with no artist and no album", path.getFileName());
        }
        TrackTags tags = read.map(FileMetadata::tags).orElseGet(TrackTags::empty);
        Boolean compilation = compilation(trimmed(tags, "COMPILATION"));
        // Perl: walk through the valid contributor roles, adding them to the database
        Map<String, List<Contributor>> contributors = contributorService.mergeAndCreateContributors(tags, compilation);

        String url = FileUrls.fileURLFromPath(path);
        Track track = tracks.findByUrl(url).orElseGet(Track::new);
        long now = System.currentTimeMillis() / 1000;
        track.setUrl(url);
        track.setTimestamp(attrs.lastModifiedTime().toMillis() / 1000);
        track.setFilesize(attrs.size());
        track.setAddedTime(addedTimes.of(track, path, run));
        track.setUpdatedTime(now);
        track.setAudio(true);
        track.setRemote(false);
        FileKind kind = FileKind.of(contentType, read.map(FileMetadata::tags));
        track.setContent_type(kind.contentType());
        track.setLossless(kind.lossless());
        audioValues(track, read.map(FileMetadata::audio));
        // Perl: $cols{cover} — the size of the picture in the file; the image of the folder and the id of the cover
        // come with the album (AlbumCovers)
        track.setCover(read.flatMap(FileMetadata::cover).map(picture -> String.valueOf(picture.length())).orElse(null));

        // Perl: _preCheckAttributes keeps the TITLE tag as it is (no trimming)
        String title = tags.first("TITLE").filter(v -> !v.isBlank()).orElse(fileName.replaceAll("\\.[^.]+$", ""));
        track.setTitle(title);
        track.setTitlesort(sortText.ignoreCaseArticles(title));
        track.setTitlesearch(SortText.ignoreCase(title, true));
        track.setTracknum(leadingNumber(trimmed(tags, "TRACKNUM")).orElse(null));
        // Perl: Bug 3759, set undef years to 0 so they're included in the count
        track.setYear(wholeNumber(trimmed(tags, "YEAR")).orElse(0));
        DiscNumbers discs = DiscNumbers.of(tags);
        track.setDisc(discs.disc());
        // Perl: processReplayGainTags — the gain and peak of the track
        track.setReplayGain(gainValue(trimmed(tags, "REPLAYGAIN_TRACK_GAIN")));
        track.setReplayPeak(gainValue(trimmed(tags, "REPLAYGAIN_TRACK_PEAK")));
        // Perl: $cols{primary_artist} = ($contributors->{ARTIST} || $contributors->{TRACKARTIST})->[0]
        track.setPrimaryArtist(ContributorService.trackPrimaryArtist(contributors));
        // Perl: _postCheckAttributes → Slim::Schema::Genre->add: several values as they are, one split, else NO_GENRE
        setGenres(track, entries.genres(tags.allTrimmed("GENRE")));
        // Perl: _createWork (classical music): the WORK tag with the first composer
        track.setWork(Optional.ofNullable(trimmed(tags, "WORK")).map(work -> entries.work(work,
                contributors.getOrDefault("COMPOSER", List.of()).stream().findFirst().orElse(null))).orElse(null));

        track.setAlbumTags(new AlbumTags(compilation, discs.discs(), tags.firstTrimmed("ALBUMSORT").orElse(null),
                tags.firstTrimmed("MUSICBRAINZ_ALBUM_ID").orElse(null),
                gainValue(trimmed(tags, "REPLAYGAIN_ALBUM_GAIN")), gainValue(trimmed(tags, "REPLAYGAIN_ALBUM_PEAK"))));
        // Perl: _preCheckAttributes — several ALBUM values joined
        track.setAlbum(albumAssignment.assign(new AlbumAssignment.Input(String.join(" / ", tags.allTrimmed("ALBUM")),
                track.getDisc(), track.getAlbumTags(), ContributorService.albumArtist(contributors),
                track.getPrimaryArtist(), url, track.getTracknum()), track.getAlbum(), run));

        Track saved = tracks.save(track);
        contributorService.createContributorRoleRelationships(contributors, saved);
        comments(saved, tags.allTrimmed("COMMENT"));
        return saved;
    }

    /** What the audio of the file is; nothing of it if it cannot be read */
    private static void audioValues(Track track, Optional<FileMetadata.Audio> audio) {
        // Perl: $tags->{SECS} = $info->{song_length_ms} / 1000; Audio::Scan reports bits per second
        track.setSecs(audio.map(a -> a.songLengthMs() / 1000.0).orElse(null));
        track.setBitrate(audio.map(a -> (float) a.bitrate()).orElse(null));
        track.setVbrScale(audio.flatMap(FileMetadata.Audio::vbrScale).map(String::valueOf).orElse(null));
        track.setSamplerate(audio.map(FileMetadata.Audio::samplerate).orElse(null));
        // Perl: only some Slim::Formats::* set SAMPLESIZE (not MP3, Ogg, APE)
        track.setSamplesize(audio.flatMap(FileMetadata.Audio::samplesize).orElse(null));
        track.setChannels(audio.flatMap(FileMetadata.Audio::channels).orElse(null));
        // Perl: TAGVERSION and DLNA_PROFILE of Slim::Formats::* (undef when the file has none)
        track.setTagversion(audio.flatMap(FileMetadata.Audio::tagVersion).orElse(null));
        track.setDlnaProfile(audio.flatMap(FileMetadata.Audio::dlnaProfile).orElse(null));
    }

    /** Perl: _createComments — the comments of the track are these, each once */
    private void comments(Track track, List<String> values) {
        comments.deleteByTrack(track);
        for (String value : new LinkedHashSet<>(values)) {
            Comment comment = new Comment();
            comment.setTrack(track);
            comment.setValue(value);
            comments.save(comment);
        }
    }

    /** The genres of the track are these (each once): a changed file or cue sheet replaces those it had */
    static void setGenres(Track track, List<Genre> genres) {
        track.getGenres().clear();
        for (Genre genre : genres) {
            if (!track.getGenres().contains(genre)) track.getGenres().add(genre);
        }
    }

    /**
     * Perl: _postCheckAttributes — COMPILATION 1/yes/true (on), 0/no/false (off), else undef; the rule for a file's
     * tag and for a cue sheet (CueImport)
     */
    static Boolean compilation(String value) {
        if (value == null) return null;
        if (COMPILATION_ON.matcher(value).matches()) return true;
        if (COMPILATION_OFF.matcher(value).matches()) return false;
        return null;
    }

    /**
     * Perl: processReplayGainTags and _createOrUpdateAlbum — a gain or peak tag as a number: without "dB" and spaces,
     * a comma as the decimal point (bug 6900); null for none or one that is no number (bug 15483)
     */
    static Float gainValue(String raw) {
        if (raw == null) return null;
        String value = raw.replaceAll("(?i)\\s*dB", "").replaceAll("\\s", "").replace(',', '.');
        if (!value.matches("[\\d\\-+.]+")) {
            if (!value.isEmpty()) LOGGER.error("Invalid ReplayGain tag: {}", raw);
            return null;
        }
        try {
            return Float.valueOf(value);
        } catch (NumberFormatException e) {
            LOGGER.error("Invalid ReplayGain tag: {}", raw);
            return null;
        }
    }

    /** The first value trimmed, null if there is none or it is blank */
    private static String trimmed(TrackTags tag, String key) {
        return tag.first(key).filter(v -> !v.isBlank()).map(String::trim).orElse(null);
    }

    /** The digits a track number starts with ("3/12" is 3) */
    private static Optional<Integer> leadingNumber(String value) {
        if (value == null) return Optional.empty();
        String digits = value.replaceAll("[^0-9].*", "");
        return digits.isEmpty() || digits.length() >= 10 ? Optional.empty() : Optional.of(Integer.parseInt(digits));
    }

    /** Perl: _preCheckAttributes — a value of only digits that is not 0; else none */
    static Optional<Integer> wholeNumber(String value) {
        if (value == null || !value.trim().matches("\\d+")) return Optional.empty();
        try {
            int number = Integer.parseInt(value.trim());
            return number == 0 ? Optional.empty() : Optional.of(number);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
