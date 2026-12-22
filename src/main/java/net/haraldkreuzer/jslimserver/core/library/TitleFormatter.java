package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackComment;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackContributor;
import net.haraldkreuzer.jslimserver.core.library.repository.TrackRepositoryCustom.TrackGenre;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import org.springframework.stereotype.Component;

import java.io.File;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A track in a title format (Perl: Slim::Music::TitleFormatter infoFormat): "TRACKNUM. TITLE (ARTIST)" becomes
 * "3. Lucky (Radiohead)". The format is parsed by {@link TitleFormat}; this fills in the values of the track, or what a
 * stream tells about itself.
 */
@Component
public class TitleFormatter {

    /** Perl: File::Spec splitpath — the drive (Windows only), the folders up to the last separator, the file */
    private static final Pattern SPLIT_PATH = File.separatorChar == '\\'
            ? Pattern.compile("^([a-zA-Z]:|\\\\\\\\[^\\\\/]+[\\\\/][^\\\\/]+)?((?:.*[\\\\/](?:\\.\\.?\\z)?)?)(.*)$",
            Pattern.DOTALL)
            : Pattern.compile("^()((?:.*/(?:\\.\\.?\\z)?)?)(.*)$", Pattern.DOTALL);

    private final TrackRepository tracks;
    private final Translations translations;
    private final DateFormats dates;
    private final ProtocolHandlers protocols;

    public TitleFormatter(TrackRepository tracks, Translations translations, DateFormats dates,
                          ProtocolHandlers protocols) {
        this.tracks = tracks;
        this.translations = translations;
        this.dates = dates;
        this.protocols = protocols;
    }

    /**
     * Perl: Slim::Music::Info::standardTitle($client, $track) — the track in this format (none: TITLE); a playlist
     * and a remote URL by their title alone
     *
     * @param format the title format of the player, null for none
     */
    public String standardTitle(Track track, String format) {
        // Perl: isPlaylistURL($fullpath) || isList($track) — every URL of a handler that is not a file is a playlist
        String url = track.getUrl();
        boolean list = ContentTypes.isList(track.getContent_type()) != null
                || url != null && protocols.isURL(url) && !FileUrls.isFileURL(url);
        return format(track, list || format == null || format.isEmpty() ? "TITLE" : format);
    }

    /** Perl: infoFormat($track, $format) — the track in this format; empty if no element of it has a value */
    public String format(Track track, String format) {
        return TitleFormat.parse(format).text(new Values(track)::of);
    }

    /**
     * Perl: infoFormat(undef, $format, undef, $meta) — what plays on a stream in this format; empty if no element of it
     * has a value
     */
    public String format(RemoteMetadata metadata, String format) {
        return TitleFormat.parse(format).text(element -> switch (element) {
            case TITLE -> metadata.title();
            case ARTIST -> metadata.artist();
            case ALBUM -> metadata.album();
            case CT -> metadata.type();
            case BITRATE -> BitRates.pretty(metadata.bitrate(), null, translations).orElse(null);
            default -> general(element);
        });
    }

    /** The elements that do not depend on the track; null for any other */
    private String general(TitleElement element) {
        return switch (element) {
            case LONGDATE -> dates.longDate(null, null);
            case SHORTDATE -> dates.shortDate(null, null);
            case CURRTIME -> dates.time(null, null, false);
            case FROM -> translations.serverLookup("FROM");
            case BY -> translations.serverLookup("BY");
            default -> null;
        };
    }

    /** The values of one track; what needs a query is read once, when an element asks for it */
    private final class Values {

        private final Track track;
        private List<TrackContributor> contributors;

        Values(Track track) {
            this.track = track;
        }

        String of(TitleElement element) {
            Album album = track.getAlbum();
            return switch (element) {
                case TITLE -> track.getTitle();
                case TITLESORT -> track.getTitlesort();
                case TRACKNUM -> plain(track.getTracknum());
                case YEAR -> plain(track.getYear());
                case SECS -> plain(track.getSecs());
                case SAMPLERATE -> plain(track.getSamplerate());
                case SAMPLESIZE -> plain(track.getSamplesize());
                case CHANNELS -> plain(track.getChannels());
                case FILESIZE -> plain(track.getFilesize());
                case CONTENT_TYPE -> track.getContent_type();
                case URL -> track.getUrl();
                case LOSSLESS -> flag(track.getLossless());
                case REMOTE -> flag(track.getRemote());
                case VBR_SCALE -> track.getVbrScale();
                case TAGVERSION -> track.getTagversion();
                case DLNA_PROFILE -> track.getDlnaProfile();
                case REPLAY_GAIN -> plain(track.getReplayGain());
                case REPLAY_PEAK -> plain(track.getReplayPeak());
                case MUSICBRAINZ_ID -> track.getMusicbrainzId();
                case LYRICS -> track.getLyrics();
                case BITRATE -> BitRates.pretty(track.getBitrate(), track.getVbrScale(), translations).orElse(null);
                case DISC -> disc(album);
                case CT -> {
                    String type = track.getContent_type();
                    yield type == null || type.isEmpty() ? null : translations.text(type.toUpperCase(Locale.ROOT));
                }
                case ALBUM -> album == null ? null : unless(album.getTitle(), "NO_ALBUM");
                case ALBUMSORT -> album == null ? null : album.getTitlesort();
                case DISCC -> album != null && album.getDiscc() != null && album.getDiscc() > 1
                        ? plain(album.getDiscc()) : null;
                case ARTIST -> artists(TrackContributor::name, track.getPrimaryArtist());
                case ARTISTSORT -> artists(TrackContributor::namesort, null);
                case COMPOSER -> first(ContributorRole.COMPOSER);
                case CONDUCTOR -> first(ContributorRole.CONDUCTOR);
                case BAND -> first(ContributorRole.BAND);
                case GENRE -> genre();
                case COMMENT -> TrackComment.joined(tracks.trackComments(List.of(track.getId())));
                case DURATION -> track.duration();
                case VOLUME -> splitPath(1);
                case PATH -> splitPath(2);
                case FILE -> {
                    String file = splitPath(3);
                    yield file == null ? null : file.replaceFirst("\\.[^.]*$", "");
                }
                case EXT -> {
                    String file = splitPath(3);
                    int dot = file == null ? -1 : file.lastIndexOf('.');
                    yield dot < 0 ? null : file.substring(dot + 1);
                }
                case FILE_EXT -> splitPath(3);
                case LONGDATE, SHORTDATE, CURRTIME, FROM, BY -> general(element);
            };
        }

        /** Perl: DISC — not the first disc of an album with fewer than two */
        private String disc(Album album) {
            Integer disc = track.getDisc();
            if (disc == null || disc == 0) return null;
            if (disc == 1 && (album == null || album.getDiscc() == null || album.getDiscc() < 2)) return null;
            return plain(disc);
        }

        /**
         * Perl: ARTIST / ARTISTSORT — the artists and track artists, each once, joined with " & ", without "No
         * Artist"; for ARTIST else the primary artist
         */
        private String artists(Function<TrackContributor, String> field, Contributor primary) {
            Predicate<TrackContributor> artist = c -> c.role() == ContributorRole.ARTIST.getId()
                    || c.role() == ContributorRole.TRACKARTIST.getId();
            String noArtist = translations.serverLookup("NO_ARTIST");
            Map<Long, String> names = new LinkedHashMap<>();
            for (TrackContributor c : contributors()) {
                if (artist.test(c) && !c.name().equals(noArtist)) names.putIfAbsent(c.id(), field.apply(c));
            }
            if (names.isEmpty() && primary != null && primary.getName() != null
                    && !primary.getName().equals(noArtist)) {
                return primary.getName();
            }
            return names.values().stream().filter(Objects::nonNull).collect(Collectors.joining(" & "));
        }

        /** Perl: COMPOSER / CONDUCTOR / BAND — the first contributor in this role */
        private String first(ContributorRole role) {
            return contributors().stream().filter(c -> c.role() == role.getId()).map(TrackContributor::name)
                    .findFirst().orElse(null);
        }

        /** Perl: GENRE — the first genre, not "No Genre" */
        private String genre() {
            List<TrackGenre> genres = tracks.trackGenres(List.of(track.getId()));
            return genres.isEmpty() ? null : unless(genres.getFirst().name(), "NO_GENRE");
        }

        /** The contributors of the track, highest role first (Perl: contributorsOfType, order_by role desc) */
        private List<TrackContributor> contributors() {
            if (contributors == null) contributors = tracks.trackContributors(List.of(track.getId()));
            return contributors;
        }

        /** A part of the path of the file (1 drive, 2 folders, 3 file), the url itself if it is not a file */
        private String splitPath(int part) {
            String url = track.getUrl();
            if (url == null || url.isEmpty()) return null;
            String path = FileUrls.isFileURL(url) ? FileUrls.pathFromFileURL(url).toString() : url;
            Matcher m = SPLIT_PATH.matcher(path);
            return m.matches() ? m.group(part) : null;
        }

        /** The name, unless it is the one the scanner gives to none (Perl: string('NO_ALBUM') …) */
        private String unless(String name, String noneToken) {
            return name == null || name.equals(translations.serverLookup(noneToken)) ? null : name;
        }
    }

    /** A number as the database holds it: 245, 245.5 */
    private static String plain(Number number) {
        if (number == null) return null;
        if (number instanceof Double || number instanceof Float) {
            return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
        }
        return number.toString();
    }

    /** A flag as the database holds it: 1, 0 */
    private static String flag(Boolean flag) {
        return flag == null ? null : flag ? "1" : "0";
    }
}
