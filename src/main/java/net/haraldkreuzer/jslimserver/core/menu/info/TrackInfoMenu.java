package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorTrack;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Artwork;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Browse;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Detail;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Folder;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Lazy;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.LongText;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Target;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Text;
import net.haraldkreuzer.jslimserver.core.playback.ReplayGain;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The information on a track of the library and what can be done with it (Perl: Slim::Menu::TrackInfo; the order is
 * defined at http://wiki.slimdevices.com/index.php/UserInterfaceHierarchy). In the play queue (context playlist) the
 * first entries change the queue ({@link PlayQueueEntries}). A stream has its own ({@link StreamInfoMenu}).
 * <p>
 * TODO Perl: Audio::Scan scan_tags (tagDump)
 */
@Service
public class TrackInfoMenu extends InfoMenu<TrackInfoMenu.About> {

    /**
     * The track of the menu; queuePosition: its position if it was chosen from the play queue (Perl: menuContext
     * playlist); libraryId: the virtual library of the list it was chosen from, null if none
     */
    public record About(Track track, OptionalInt queuePosition, String libraryId) {
    }

    private static final Pattern HTTP_LINK =
            Pattern.compile("\\b(http://[A-Za-z0-9\\-_.!~*'();/?:@&=+$,]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern WWW_LINK =
            Pattern.compile("\\b(www\\.[A-Za-z0-9\\-_.!~*'();/?:@&=+$,]+)", Pattern.CASE_INSENSITIVE);

    private final LibraryCatalog catalog;
    private final ContributorService contributorService;
    private final Translations translations;

    public TrackInfoMenu(LibraryCatalog catalog, ContributorService contributorService, Translations translations,
                         PlayQueueEntries playQueue, BitrateEntry bitrate) {
        this.translations = translations;
        this.catalog = catalog;
        this.contributorService = contributorService;

        register(jive("addtrack", "top", null,
                (c, a) -> playQueue.addToEnd(c, a.queuePosition(), a.track().getId())));
        register(jive("addtracknext", null, "playitem",
                (c, a) -> playQueue.playNext(c, a.queuePosition(), a.track().getId())));
        register(jive("playitem", null, "contributors",
                (c, a) -> playQueue.play(c, a.queuePosition(), a.track().getId())));
        register(jive("artwork", "year", null, TrackInfoMenu::showArtwork));
        register(Provider.after("contributors", "top", this::contributors));
        register(Provider.after("album", "contributors", TrackInfoMenu::album));
        register(Provider.after("genres", "album", this::genres));
        register(Provider.after("year", "genres", TrackInfoMenu::year));
        register(Provider.after("comment", "year", this::comment));
        register(Provider.after("lyrics", "comment", TrackInfoMenu::lyrics));
        register(Provider.after("moreinfo", "comment", TrackInfoMenu::moreInfo));
        register(moreInfo("tracknum", "moreinfo", TrackInfoMenu::trackNum));
        register(moreInfo("disc", "moreinfo", TrackInfoMenu::disc));
        register(moreInfo("type", "tracknum", TrackInfoMenu::contentType));
        register(moreInfo("duration", "type", TrackInfoMenu::duration));
        register(moreInfo("replaygain", "duration", TrackInfoMenu::replayGain));
        register(moreInfo("bitrate", "replaygain", (c, a) -> bitrate.of(c, a.track().getUrl(), a.track().getBitrate(),
                a.track().getVbrScale())));
        register(moreInfo("samplerate", "bitrate", TrackInfoMenu::sampleRate));
        register(moreInfo("samplesize", "samplerate", TrackInfoMenu::sampleSize));
        register(moreInfo("filesize", "samplesize", this::fileSize));
        register(moreInfo("url", "filesize", this::url));
        register(moreInfo("modtime", "url", TrackInfoMenu::fileModTime));
        register(moreInfo("tagversion", "modtime", TrackInfoMenu::tagVersion));
        register(moreInfo("tagdump", "tagversion", TrackInfoMenu::tagDump));
    }

    private static Provider<About> jive(String name, String after, String before,
                                        BiFunction<MenuContext, About, List<DisplayEntry>> items) {
        return new Provider<>(name, after, before, null, null, true, items);
    }

    private static Provider<About> moreInfo(String name, String after,
                                            BiFunction<MenuContext, About, List<DisplayEntry>> items) {
        return new Provider<>(name, after, null, null, "moreinfo", false, items);
    }

    @Override
    protected String name() {
        return "SONG_INFO";
    }

    /** Perl: $track->title — the title of the track */
    @Override
    protected MenuText title(MenuContext context, About about) {
        return MenuText.text(about.track().getTitle());
    }

    /** Perl: showArtwork — only if the track has a cover (Perl: coverArtExists, without reading the artwork) */
    private static List<DisplayEntry> showArtwork(MenuContext context, About about) {
        // TODO Perl: $self->coverArt (reads the artwork when the cover column is undefined)
        if (about.track().getCover() == null) return List.of();
        return List.of(new Artwork(MenuText.token("SHOW_ARTWORK_SINGLE"), about.track().getId()));
    }

    // -------------------------------------------------------------------------
    // Links into the library
    // -------------------------------------------------------------------------

    /** Perl: infoContributors — each role; a link for the roles shown among the artists */
    private List<DisplayEntry> contributors(MenuContext context, About about) {
        List<String> roles = ContributorRole.contributorRoles();

        // the roles the user wants to see among the artists get a link
        Set<String> linkRoles = new LinkedHashSet<>(contributorService.rolesInArtists());
        linkRoles.addAll(List.of("ARTIST", "TRACKARTIST", "ALBUMARTIST"));

        List<ContributorTrack> contributorTracks = catalog.trackContributors(about.track());

        // Loop through the contributor types and append
        List<DisplayEntry> items = new ArrayList<>();
        for (String role : roles) {
            for (Contributor contributor : contributorsOfType(contributorTracks, role)) {
                items.add(linkRoles.contains(role)
                        ? new Browse(role, MenuText.text(contributor.getName()), new Target.Artist(contributor.getId()),
                                true, about.libraryId())
                        : new Detail(role, MenuText.text(contributor.getName())));
            }
        }
        return items;
    }

    /** Perl: Slim::Schema::Track contributorsOfType($type) — distinct contributors of the role */
    private static List<Contributor> contributorsOfType(List<ContributorTrack> contributorTracks, String type) {
        int role = ContributorRole.typeToRole(type);
        Map<Long, Contributor> contributors = new LinkedHashMap<>();
        for (ContributorTrack ct : contributorTracks) {
            if (ct.getRole() == role) contributors.putIfAbsent(ct.getContributor().getId(), ct.getContributor());
        }
        return new ArrayList<>(contributors.values());
    }

    /** Perl: infoAlbum */
    private static List<DisplayEntry> album(MenuContext context, About about) {
        Album album = about.track().getAlbum();
        if (album == null) return List.of();
        return List.of(new Browse("ALBUM", MenuText.text(album.getTitle()), new Target.Album(album.getId()), true,
                about.libraryId()));
    }

    /** Perl: infoGenres — $track->genres */
    private List<DisplayEntry> genres(MenuContext context, About about) {
        List<DisplayEntry> items = new ArrayList<>();
        for (Named genre : catalog.trackGenres(about.track().getId())) {
            items.add(new Browse("GENRE", MenuText.text(genre.name()), new Target.Genre(genre.id()), true,
                    about.libraryId()));
        }
        return items;
    }

    /** Perl: infoYear */
    private static List<DisplayEntry> year(MenuContext context, About about) {
        Integer year = about.track().getYear();
        if (year == null || year == 0) return List.of();
        return List.of(new Browse("YEAR", MenuText.text(year), new Target.Year(year), true, about.libraryId()));
    }

    // -------------------------------------------------------------------------
    // Texts
    // -------------------------------------------------------------------------

    /** Perl: infoComment — urls in comments become links */
    private List<DisplayEntry> comment(MenuContext context, About about) {
        String c = trackComment(about.track());
        if (c == null || c.matches("(?s)^\\s*$")) return List.of();

        Matcher m = HTTP_LINK.matcher(c);
        if (m.find()) {
            c = m.replaceAll("<a href=\"$1\" target=\"_blank\">$1</a>");
        } else {
            // handle emusic-type urls which don't have http://
            c = WWW_LINK.matcher(c).replaceAll("<a href=\"http://$1\" target=\"_blank\">$1</a>");
        }
        return List.of(new Folder(MenuText.token("COMMENT"),
                List.of(new LongText("COMMENT", MenuText.text(paragraphs(c))))));
    }

    /** Perl: Slim::Schema::Track comment */
    private String trackComment(Track track) {
        return catalog.trackComment(track.getId());
    }

    /** Perl: infoLyrics */
    private static List<DisplayEntry> lyrics(MenuContext context, About about) {
        String lyrics = about.track().getLyrics();
        if (lyrics == null || lyrics.isEmpty()) return List.of();
        return List.of(new Folder(MenuText.token("LYRICS"),
                List.of(new LongText("LYRICS", MenuText.text(paragraphs(lyrics))))));
    }

    /** line ends as \n, at most one empty line */
    private static String paragraphs(String text) {
        return text.replace("\r\n", "\n").replace("\r", "\n").replaceAll("\n\n+", "\n\n");
    }

    /** Perl: infoMoreInfo — a context menu with the details below */
    private static List<DisplayEntry> moreInfo(MenuContext context, About about) {
        return List.of(new Folder(MenuText.token("MOREINFO"), List.of(), true));
    }

    // -------------------------------------------------------------------------
    // More info
    // -------------------------------------------------------------------------

    /** Perl: infoTrackNum */
    private static List<DisplayEntry> trackNum(MenuContext context, About about) {
        Integer tracknum = about.track().getTracknum();
        return tracknum != null && tracknum != 0 ? List.of(new Detail("TRACK_NUMBER", MenuText.text(tracknum)))
                : List.of();
    }

    /** Perl: infoDisc — the disc of the track, else of the album, with the number of discs */
    private static List<DisplayEntry> disc(MenuContext context, About about) {
        Track track = about.track();
        Album album = track.getAlbum();
        if (album == null) return List.of();

        Integer disc = track.getDisc() != null && track.getDisc() != 0 ? track.getDisc() : album.getDisc();
        Integer discc = album.getDiscc();
        return disc != null && disc != 0 && discc != null && discc != 0
                ? List.of(new Detail("DISC", MenuText.text(disc + "/" + discc))) : List.of();
    }

    /** Perl: infoContentType — some plugin protocol handlers return a ct string which is not a string token */
    private static List<DisplayEntry> contentType(MenuContext context, About about) {
        String ct = about.track().contentType();
        if (ct == null || ct.isEmpty()) ct = "unk";
        return List.of(new Detail("TYPE", MenuText.tokenOr(ct.toUpperCase(Locale.ROOT), ct)));
    }

    /** Perl: infoDuration */
    private static List<DisplayEntry> duration(MenuContext context, About about) {
        String duration = about.track().duration();
        return !duration.isEmpty() ? List.of(new Detail("LENGTH", MenuText.text(duration)))
                : List.of();
    }

    /** Perl: infoReplayGain — of the track and of its album */
    private static List<DisplayEntry> replayGain(MenuContext context, About about) {
        Track track = about.track();
        List<DisplayEntry> items = new ArrayList<>();

        Float replaygain = track.getReplayGain();
        if (replaygain != null && replaygain != 0) {
            items.add(replayGainItem(replaygain, track.getReplayPeak(), "REPLAYGAIN"));
        }
        Album album = track.getAlbum();
        if (album != null && album.getReplayGain() != null && album.getReplayGain() != 0) {
            items.add(replayGainItem(album.getReplayGain(), album.getReplayPeak(), "ALBUMREPLAYGAIN"));
        }
        return items;
    }

    /** Perl: _replayGainItem — "-7.20 dB", with the reduced gain if it would clip */
    static Detail replayGainItem(Float gain, Float peak, String label) {
        double replaygain = gain.doubleValue();
        double noclip = ReplayGain.preventClipping(replaygain, peak != null ? peak.doubleValue() : null);
        MenuText value = MenuText.text(String.format(Locale.ROOT, "%2.2f dB", replaygain));
        if (noclip < replaygain) {
            // Gain was reduced to avoid clipping
            value = MenuText.join(value, MenuText.text(" ("), MenuText.token("REDUCED_TO_PREVENT_CLIPPING",
                    String.format(Locale.ROOT, "%2.2f dB", noclip)), MenuText.text(")"));
        }
        return new Detail(label, value);
    }

    /** Perl: infoSampleRate */
    private static List<DisplayEntry> sampleRate(MenuContext context, About about) {
        Integer sampleRate = about.track().getSamplerate();
        return sampleRate != null && sampleRate != 0
                ? List.of(new Detail("SAMPLERATE",
                        MenuText.text(String.format(Locale.ROOT, "%.1f kHz", sampleRate / 1000.0))))
                : List.of();
    }

    /** Perl: infoTagVersion — the tag formats of the file, if it has any */
    private static List<DisplayEntry> tagVersion(MenuContext context, About about) {
        String version = about.track().getTagversion();
        return version != null && !version.isEmpty()
                ? List.of(new Detail("TAGVERSION", MenuText.text(version)))
                : List.of();
    }

    /** Perl: infoSampleSize — the sample size, where the scan stored one */
    private static List<DisplayEntry> sampleSize(MenuContext context, About about) {
        Integer samplesize = about.track().getSamplesize();
        return samplesize != null && samplesize != 0
                ? List.of(new Detail("SAMPLESIZE", MenuText.join(MenuText.text(samplesize), MenuText.token("BITS"))))
                : List.of();
    }

    /** Perl: infoFileSize */
    private List<DisplayEntry> fileSize(MenuContext context, About about) {
        Long len = about.track().getFilesize();
        return len != null && len != 0
                ? List.of(new Detail("FILELENGTH", MenuText.text(translations.delimitThousands(len)))) : List.of();
    }

    /** Perl: infoUrl — the path of the file (the web UI offers it for download) */
    private List<DisplayEntry> url(MenuContext context, About about) {
        String turl = about.track().getUrl();
        if (turl == null || turl.isEmpty()) return List.of();
        return List.of(new DisplayEntry.FileLocation(FileUrls.pathFromFileURL(turl).toString(), about.track().getId()));
    }

    /** Perl: infoFileModTime — buildModificationTime($track->timestamp) */
    private static List<DisplayEntry> fileModTime(MenuContext context, About about) {
        Track track = about.track();
        // no timestamp: 0, which the presentation shows as now (Perl: localtime(undef))
        long timestamp = track.getTimestamp() != null ? track.getTimestamp() : 0;
        return List.of(new Detail("MODTIME", new MenuText.DateAndTime(timestamp)));
    }

    /**
     * Perl: infoTagDump — the raw tags of the file (Audio::Scan->scan_tags).
     * TODO Perl: Audio::Scan scan_tags is not ported (the format readers of core.format give the tags under Perl's
     * names, not the raw ones of the file) — the menu shows the error item like Perl when the scan fails
     */
    private static List<DisplayEntry> tagDump(MenuContext context, About about) {
        Track track = about.track();
        if (!Boolean.TRUE.equals(track.getAudio()) || !FileUrls.isFileURL(track.getUrl())) return List.of();
        return List.of(new Lazy(MenuText.token("VIEW_TAGS"),
                () -> List.of(new Text(MenuText.text("Audio::Scan scan_tags is not ported"))), true));
    }
}
