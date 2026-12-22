package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.entity.LibraryItem;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.TrackList.Detail;
import net.haraldkreuzer.jslimserver.core.library.BitRates;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The tags of the track answers (titles, the playlist_loop of status, playlists tracks): the tag letters as the details
 * of {@link TrackList}, and each tag letter as its LMS key with the Perl type (Perl: Queries.pm _getTagDataForTracks
 * for the joins of the tags, _songDataFromHash, _addSong, %tagMap, %colMap). Remote entries of a play queue come from
 * the queue (Perl: _songData of a Slim::Schema::RemoteTrack).
 */
@Component
public class TrackTags {

    private final TrackList trackList;
    private final Translations translations;
    private final RemoteTitles remoteTitles;

    public TrackTags(TrackList trackList, Translations translations, RemoteTitles remoteTitles) {
        this.trackList = trackList;
        this.translations = translations;
        this.remoteTitles = remoteTitles;
    }

    /** Perl: _getTagDataForTracks — what the tags need besides the track: the joins and the extra queries */
    public static Set<Detail> details(String tags) {
        Set<Detail> details = EnumSet.noneOf(Detail.class);
        if (tags == null || tags.equals("CC") || tags.equals("II")) return details;
        if (tags.contains("g") || tags.contains("p")) details.add(Detail.GENRE);
        if (tags.contains("a") || tags.contains("s")) details.add(Detail.ARTIST);
        if (tags.matches(".*[lqJCX].*")) details.add(Detail.ALBUM);
        if (tags.contains("A") || tags.contains("S")) details.add(Detail.ARTISTS);
        if (tags.contains("G") || tags.contains("P")) details.add(Detail.GENRES);
        if (tags.contains("k")) details.add(Detail.COMMENTS);
        return details;
    }

    /**
     * The data of these tracks for the tags, by track id (Perl: _getTagDataForTracks with trackIds); none for tags CC
     * (count only)
     */
    public Map<Long, TrackList.Track> tracks(List<Long> trackIds, String tags) {
        if ("CC".equals(tags) || trackIds.isEmpty()) return Map.of();
        Map<Long, TrackList.Track> byId = new LinkedHashMap<>();
        for (TrackList.Track track : trackList.all(TrackList.Filter.of(trackIds), null, details(tags))) {
            byId.put(track.row().id(), track);
        }
        return byId;
    }

    /**
     * Perl: the contributors of tags A/S by LMS key ("artist", "albumartist_ids" …): the ids joined with ", ", the names
     * with ", " (with tag AA: ",")
     */
    private static Map<String, String> contributors(TrackList.Track track, String tags) {
        String separator = tags.contains("AA") ? "," : ", ";
        Map<String, String> contributors = new LinkedHashMap<>();
        track.artists().forEach((role, artists) -> {
            String key = role.name().toLowerCase(Locale.ROOT);
            // joined with ", " as in Perl (a name with ", " in it splits there too)
            if (tags.contains("S")) {
                contributors.put(key + "_ids", artists.stream().map(a -> String.valueOf(a.id()))
                        .collect(Collectors.joining(", ")));
            }
            if (tags.contains("A")) {
                contributors.put(key, artists.stream().map(Named::name).collect(Collectors.joining(separator)));
            }
        });
        return contributors;
    }

    /** Perl: the comments of tag k, joined with " / " */
    private static String comment(TrackList.Track track) {
        String comment = null;
        for (String c : track.comments()) comment = PerlUtils.isTrue(comment) ? comment + " / " + c : c;
        return comment;
    }

    // -------------------------------------------------------------------------
    // The answer of a track
    // -------------------------------------------------------------------------

    /** A tag of a library track: the name of its result key and its value (null: not known) */
    private record Column(String key, Object value) {
    }

    /**
     * Perl: Queries.pm %tagMap and %colMap — the key and value of a tag of a library track; null for a tag a library
     * track does not answer (e.g. 'B', which only remote tracks have). The subs of %colMap give 1/0.
     * TODO Perl: bpm (m) — not in the Java query
     */
    private Column column(char tag, TrackList.Track data) {
        TrackTagRow r = data.row();
        return switch (tag) {
            case 'g' -> new Column("genre", r.genreName());
            case 'G' -> new Column("genres", data.genres().isEmpty() ? null
                    : data.genres().stream().map(Named::name).collect(Collectors.joining(", ")));
            case 'p' -> new Column("genre_id", r.genreId());
            case 'P' -> new Column("genre_ids", data.genres().isEmpty() ? null
                    : data.genres().stream().map(g -> String.valueOf(g.id())).collect(Collectors.joining(", ")));
            case 'a' -> new Column("artist", r.contributorName());
            case 's' -> new Column("artist_id", r.contributorId());
            case 'l' -> new Column("album", r.albumTitle());
            case 'e' -> new Column("album_id", r.album());
            case 'd' -> new Column("duration", r.secs());
            case 'i' -> new Column("disc", r.disc());
            case 'q' -> new Column("disccount", r.albumDiscc());
            case 't' -> new Column("tracknum", r.tracknum());
            case 'y' -> new Column("year", r.year());
            case 'M' -> new Column("musicmagic_mixable", 0);
            case 'k' -> new Column("comment", comment(data));
            case 'o' -> new Column("type", r.contentType());
            // Perl: buildPrettyBitRate gives 0 without a bitrate
            case 'r' -> new Column("bitrate",
                    BitRates.pretty(r.bitrate(), r.vbrScale(), translations).<Object>map(s -> s).orElse(0));
            case 'f' -> new Column("filesize", r.filesize());
            case 'j' -> new Column("coverart", PerlUtils.isTrue(r.cover()) ? 1 : 0);
            case 'J' -> new Column("artwork_track_id", r.albumArtwork());
            case 'n' -> new Column("modificationTime", r.timestamp());
            case 'D' -> new Column("addedTime", r.addedTime());
            case 'U' -> new Column("lastUpdated", r.updatedTime());
            case 'C' -> new Column("compilation", PerlUtils.isTrue(r.albumCompilation()) ? 1 : 0);
            case 'Y' -> new Column("replay_gain", r.replayGain());
            case 'X' -> new Column("album_replay_gain", r.albumReplayGain());
            case 'T' -> new Column("samplerate", r.samplerate());
            case 'I' -> new Column("samplesize", r.samplesize());
            case 'u' -> new Column("url", r.url());
            case 'w' -> new Column("lyrics", r.lyrics());
            case 'x' -> new Column("remote", PerlUtils.isTrue(r.remote()) ? 1 : 0);
            case 'c' -> new Column("coverid", r.coverid());
            case 'H' -> new Column("channels", r.channels());
            case 'v' -> new Column("tagversion", r.tagversion());
            case 'F' -> new Column("dlna_profile", r.dlnaProfile());
            default -> null;
        };
    }

    /** Perl: Queries.pm _songDataFromHash */
    public Map<String, Object> songData(TrackList.Track data, String tags) {
        Map<String, Object> returnHash = new LinkedHashMap<>();

        returnHash.put("id", data.row().id());
        returnHash.put("title", data.row().title());

        // Perl changes the hash at tag A (implied track artist), a later S sees it
        Map<String, String> contributors = contributors(data, tags);
        List<String> contributorRoles = ContributorRole.contributorRoles();

        // loop so that stuff is returned in the order given...
        for (char tag : tags.toCharArray()) {
            // Special case for A/S which return multiple keys
            if (tag == 'A') {
                // if we don't have an explicit track artist defined, we're going to assume the track's artist was the track artist
                if (PerlUtils.isTrue(contributors.get("artist")) && PerlUtils.isTrue(contributors.get("albumartist"))
                        && !Objects.equals(contributors.get("artist"), contributors.get("albumartist"))
                        && !PerlUtils.isTrue(contributors.get("trackartist"))) {
                    contributors.put("trackartist", contributors.get("artist"));
                    contributors.put("trackartist_ids", contributors.get("artist_ids"));
                }

                for (String role : contributorRoles) {
                    role = role.toLowerCase(Locale.ROOT);
                    if (contributors.get(role) != null) returnHash.put(role, contributors.get(role));
                }
            } else if (tag == 'S') {
                for (String role : contributorRoles) {
                    role = role.toLowerCase(Locale.ROOT);
                    if (contributors.get(role + "_ids") != null) returnHash.put(role + "_ids", contributors.get(role + "_ids"));
                }
            }
            // eg. the web UI is requesting some tags which are only available for remote tracks,
            // such as 'B' (custom button handler). They would return empty here - ignore them.
            else if (column(tag, data) instanceof Column(String key, Object value)) {
                // Perl: defined $value && $value ne '' — the comparison turns integers into strings,
                // floating point values (secs, replay gain) stay numbers
                if (value != null && !"".equals(String.valueOf(value))) {
                    returnHash.put(key, value instanceof Double || value instanceof Float ? value : String.valueOf(value));
                }
            }
        }

        return returnHash;
    }

    /**
     * Perl: _songData for a track object — "special case for remote flag, since we had to evaluate it
     * anyway, only include it if it is true": tag x is dropped for local tracks (the hash path of
     * _songDataFromHash outputs remote 0).
     */
    public static String objectTags(String tags, LibraryItem item) {
        boolean isRemote = item instanceof Track t && Boolean.TRUE.equals(t.getRemote());
        return isRemote || tags == null ? tags : tags.replace("x", "");
    }

    /** Perl: Queries.pm _addSong($request, $loop, $index, $hash, $tags, $prefixKey, $prefixVal) */
    public void addSong(Request request, String loop, int index, TrackList.Track data, String tags,
                        String prefixKey, Object prefixVal) {
        // get the hash with the data
        add(request, loop, index, songData(data, tags), prefixKey, prefixVal);
    }

    /**
     * Perl: _songData of a Slim::Schema::RemoteTrack — the entry of the play queue with what the handler of its URL
     * tells (getMetadataFor, {@link RemoteTitles#metadata}): id (negative, Perl: -int($self), a string), title (the
     * handler's, else the entry's), artist, album, cover, type and bitrate of the handler, remote_title
     * (N: the title of the entry for a stream without duration of which the handler tells a title), and what a remote
     * track answers itself — coverart and year 0, duration 0 for a live stream, coverid (the id, Perl: RemoteTrack
     * coverid). Not ported: tag B (buttons of a handler).
     */
    public Map<String, Object> remoteSongData(RemoteEntry remote, String tags) {
        Optional<RemoteMetadata> meta = remoteTitles.metadata(remote);
        String title = meta.map(RemoteMetadata::title).filter(PerlUtils::isTrue).orElseGet(() -> remoteTitles.title(remote));
        String artist = meta.map(RemoteMetadata::artist).orElse(null);
        String album = meta.map(RemoteMetadata::album).orElse(null);

        Map<String, Object> hash = new LinkedHashMap<>();
        String id = String.valueOf(remoteTitles.track(remote).getId());
        hash.put("id", id);
        hash.put("title", title);
        for (char tag : (tags != null ? tags : "").toCharArray()) {
            switch (tag) {
                case 'x' -> hash.put("remote", 1);
                case 'c' -> hash.put("coverid", id);
                case 'u' -> hash.put("url", remote.url());
                case 'd' -> hash.put("duration", remote.duration() > 0 ? (Object) remote.duration() : "0");
                case 'j' -> hash.put("coverart", "0");
                case 'y' -> hash.put("year", "0");
                // Perl: tag a and, replacing the contributors, tag A give the handler's artist as 'artist'
                case 'a', 'A' -> { if (PerlUtils.isTrue(artist)) hash.put("artist", artist); }
                case 'l' -> { if (PerlUtils.isTrue(album)) hash.put("album", album); }
                // Perl: the handler's type, else the content type of the RemoteTrack ("src" for Line-In)
                case 'o' -> meta.map(RemoteMetadata::type).filter(PerlUtils::isTrue)
                        .or(() -> Optional.ofNullable(remoteTitles.contentType(remote)))
                        .ifPresent(type -> hash.put("type", type));
                // Perl: prettyBitRate gives 0 without a bitrate
                case 'r' -> hash.put("bitrate", BitRates.pretty(meta.map(RemoteMetadata::bitrate).orElse(null), null,
                        translations).orElse("0"));
                // Perl: the handler's cover, through the image proxy (_songData: proxiedImage for K); without a
                // handler that tells one the image the entry came with
                case 'K' -> remoteTitles.image(remote)
                        .ifPresent(cover -> hash.put("artwork_url", ImageProxy.proxiedImage(cover)));
                // Perl: "special case, remote stream name" — a stream without duration whose handler tells a title
                // and no album shows the title of its entry as remote_title
                case 'N' -> {
                    String name = remoteTitles.title(remote);
                    if (remote.duration() <= 0 && meta.map(RemoteMetadata::title).filter(PerlUtils::isTrue).isPresent()
                            && album == null && PerlUtils.isTrue(name)) {
                        hash.put("remote_title", name);
                    }
                }
                default -> { }
            }
        }
        return hash;
    }

    /** Perl: _addSong — the hash into the result loop, the prefix (e.g. "playlist index") in the first position */
    public void add(Request request, String loop, int index, Map<String, Object> hash, String prefixKey,
                    Object prefixVal) {
        if (prefixKey != null) request.addResultLoop(loop, index, prefixKey, prefixVal);
        hash.forEach((k, v) -> request.addResultLoop(loop, index, k, v));
    }
}
