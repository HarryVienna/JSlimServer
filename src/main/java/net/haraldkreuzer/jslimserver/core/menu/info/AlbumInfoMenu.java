package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.library.entity.Album;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorAlbum;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.LibraryCatalog;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Browse;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Detail;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Enqueue;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.ListScope;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Playable;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Target;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem.Placement;
import net.haraldkreuzer.jslimserver.core.library.ContributorService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The information on an album and what can be done with it (Perl: Slim::Menu::AlbumInfo; Squeezer opens it from the
 * menu of an album's track list). Playing it keeps to the list it was chosen from (e.g. only the tracks of the
 * artist on a compilation).
 */
@Service
public class AlbumInfoMenu extends InfoMenu<AlbumInfoMenu.About> {

    /** The album of the menu and the list it was chosen from */
    public record About(Album album, ListScope scope) {
    }

    private final LibraryCatalog catalog;
    private final ContributorService contributorService;

    public AlbumInfoMenu(LibraryCatalog catalog, ContributorService contributorService) {
        this.catalog = catalog;
        this.contributorService = contributorService;

        register(Provider.after("addalbum", "top", (MenuContext c, About a) -> enqueue(c, a, Placement.END, "ADD_TO_END")));
        register(Provider.after("addalbumnext", "addalbum", (MenuContext c, About a) -> enqueue(c, a, Placement.NEXT, "PLAY_NEXT")));
        register(Provider.after("playitem", "addalbumnext", (MenuContext c, About a) -> enqueue(c, a, Placement.PLAY, "PLAY")));
        // Perl: artwork is commented out
        register(Provider.after("contributors", "top", this::contributors));
        register(Provider.after("year", "top", AlbumInfoMenu::year));
        register(Provider.after("duration", "year", this::duration));
        register(Provider.after("replaygain", "year", AlbumInfoMenu::replayGain));
        register(Provider.after("disc", "year", AlbumInfoMenu::disc));
        register(Provider.after("compilation", "year", AlbumInfoMenu::compilation));
    }

    @Override
    protected String name() {
        return "ALBUM_INFO";
    }

    @Override
    protected MenuText title(MenuContext context, About about) {
        return MenuText.text(about.album().getTitle());
    }

    /** Perl: addAlbum / playAlbum — nothing without a player */
    private static List<DisplayEntry> enqueue(MenuContext context, About about, Placement placement, String token) {
        if (context.player() == null) return List.of();
        return List.of(new Enqueue(MenuText.token(token), new Playable.Album(about.album().getId(), about.scope()),
                placement));
    }

    /** Perl: infoContributors — each role; a link for the roles shown among the artists */
    private List<DisplayEntry> contributors(MenuContext context, About about) {
        List<String> roles = ContributorRole.contributorRoles();

        // the roles the user wants to see among the artists get a link
        Set<String> linkRoles = new LinkedHashSet<>(contributorService.rolesInArtists());
        linkRoles.addAll(List.of("ARTIST", "TRACKARTIST", "ALBUMARTIST"));

        List<ContributorAlbum> contributorAlbums = catalog.albumContributors(about.album());

        // Loop through the contributor types and append
        List<DisplayEntry> items = new ArrayList<>();
        for (String role : roles) {
            for (Contributor contributor : artistsForRole(contributorAlbums, role)) {
                items.add(linkRoles.contains(role)
                        ? new Browse(role, MenuText.text(contributor.getName()), new Target.Artist(contributor.getId()), true,
                                about.scope().libraryId())
                        : new Detail(role, MenuText.text(contributor.getName())));
            }
        }
        return items;
    }

    /**
     * Perl: Slim::Schema::Album artistsForRoles($role) — the distinct contributors of the role. Perl orders by
     * 'role desc'; SQLite satisfies that by reading the primary key (role, contributor, album) backwards, so the
     * contributors come by id descending (checked against LMS 8.3.0: ai_compilation, 58 artists).
     */
    private static List<Contributor> artistsForRole(List<ContributorAlbum> contributorAlbums, String type) {
        int role = ContributorRole.typeToRole(type);
        Map<Long, Contributor> contributors = new LinkedHashMap<>();
        for (ContributorAlbum ca : contributorAlbums) {
            if (ca.getRole() == role) contributors.putIfAbsent(ca.getContributor().getId(), ca.getContributor());
        }
        List<Contributor> result = new ArrayList<>(contributors.values());
        result.sort(Comparator.comparing(Contributor::getId).reversed());
        return result;
    }

    /** Perl: infoYear — the year link of the album info names no virtual library */
    private static List<DisplayEntry> year(MenuContext context, About about) {
        Integer year = about.album().getYear();
        if (year == null || year == 0) return List.of();
        return List.of(new Browse("YEAR", MenuText.text(year), new Target.Year(year), false, null));
    }

    /** Perl: infoDuration — Slim::Schema::Album duration, m:ss over all tracks, none if one has no secs */
    private List<DisplayEntry> duration(MenuContext context, About about) {
        double secs = 0;
        for (Track track : catalog.albumTracks(about.album().getId())) {
            if (track.getSecs() == null) return List.of();
            secs += track.getSecs();
        }
        // Perl: sprintf('%s:%02s', int($secs / 60), $secs % 60) — % works on the integer part
        long whole = (long) secs;
        return List.of(new Detail("ALBUMLENGTH",
                MenuText.text(String.format(Locale.ROOT, "%d:%02d", (long) (secs / 60), whole % 60))));
    }

    /** Perl: infoReplayGain */
    private static List<DisplayEntry> replayGain(MenuContext context, About about) {
        Album album = about.album();
        if (album.getReplayGain() == null || album.getReplayGain() == 0) return List.of();
        return List.of(TrackInfoMenu.replayGainItem(album.getReplayGain(), album.getReplayPeak(), "ALBUMREPLAYGAIN"));
    }

    /** Perl: infoDisc */
    private static List<DisplayEntry> disc(MenuContext context, About about) {
        Integer disc = about.album().getDisc();
        Integer discc = about.album().getDiscc();
        return disc != null && disc != 0 && discc != null && discc != 0
                ? List.of(new Detail("DISC", MenuText.text(disc + "/" + discc))) : List.of();
    }

    /** Perl: infoCompilation */
    private static List<DisplayEntry> compilation(MenuContext context, About about) {
        return Boolean.TRUE.equals(about.album().getCompilation())
                ? List.of(new Detail("COMPILATION", MenuText.token("YES"))) : List.of();
    }
}
