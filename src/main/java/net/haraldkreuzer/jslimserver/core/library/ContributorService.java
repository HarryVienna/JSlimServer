package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.format.TrackTags;
import net.haraldkreuzer.jslimserver.core.library.entity.Contributor;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorTrack;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorRepository;
import net.haraldkreuzer.jslimserver.core.library.repository.ContributorTrackRepository;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Contributors and their roles: creates contributors from the scanned tags, writes contributor_track /
 * contributor_album and answers which roles count as "artists".
 * Perl: the contributor parts of Slim::Schema and Slim::Schema::Contributor.
 * The contributor tags come as {@link TrackTags} (Perl's tag names).
 */
@Service
public class ContributorService {

    private static final Logger log = LoggerFactory.getLogger(ContributorService.class);

    /**
     * The tags read for the contributors: their roles, sort names and MusicBrainz ids (Perl: the roles of the formats)
     */
    private static final List<String> CONTRIBUTOR_TAGS = List.of("ARTIST", "TRACKARTIST", "ALBUMARTIST", "BAND",
            "COMPOSER", "CONDUCTOR", "ARTISTSORT", "TRACKARTISTSORT", "ALBUMARTISTSORT", "COMPOSERSORT",
            "MUSICBRAINZ_ARTIST_ID", "MUSICBRAINZ_ALBUMARTIST_ID");

    private final ContributorRepository contributorRepository;
    private final ContributorTrackRepository contributorTrackRepository;
    private final SettingsStore settings;
    private final Translations translations;
    private final SortText sortText;

    public ContributorService(ContributorRepository contributorRepository,
                              ContributorTrackRepository contributorTrackRepository,
                              SettingsStore settings, Translations translations, SortText sortText) {
        this.translations = translations;
        this.sortText = sortText;
        this.contributorRepository = contributorRepository;
        this.contributorTrackRepository = contributorTrackRepository;
        this.settings = settings;
    }

    /**
     * Perl: Slim::Schema::Contributor add — splits the tag (and its sort tag and MusicBrainz id the
     * same way), creates every missing contributor and returns all of them in tag order.
     * Unlike Perl: 'extid' gibt es in der Java-Tabelle nicht (nur für Online-Bibliotheken).
     *
     * @param artist   the values of the tag (several: a Vorbis comment array)
     * @param brainzID the values of MUSICBRAINZ_<ROLE>_ID, empty if none
     * @param sortBy   the values of <ROLE>SORT, empty if none
     */
    private List<Contributor> add(List<String> artist, List<String> brainzID, List<String> sortBy) {
        List<Contributor> contributors = new ArrayList<>();

        // Bug 1955 - force the creation of a second contributorTrack entry for ARTIST & COMPOSER with the same value
        String splitList = settings.get(LibrarySettings.AREA).library().splitList();
        List<String> artistList = TagSplitter.names(artist, splitList);
        List<String> sortedList = sortBy.isEmpty() ? artistList : TagSplitter.names(sortBy, splitList);

        // Bug 9725, split MusicBrainz tag to support multiple artists
        List<String> brainzIDList = TagSplitter.names(brainzID, splitList);

        for (int i = 0; i < artistList.size(); i++) {
            // Bug 10324, we now match only the exact name
            String name     = artistList.get(i);
            String search   = SortText.ignoreCase(name, true);
            String sortName = i < sortedList.size() && !sortedList.get(i).isEmpty() ? sortedList.get(i) : name;
            String sort     = sortText.ignoreCaseArticles(sortName);
            String mbid     = i < brainzIDList.size() ? brainzIDList.get(i) : null;

            Optional<Contributor> existing = contributorRepository.findByName(name);
            Contributor contributor;
            if (existing.isEmpty()) {
                contributor = new Contributor();
                contributor.setName(name);
                contributor.setNamesort(sort);
                contributor.setNamesearch(search);
                contributor.setMusicbrainzId(mbid);
                contributor = contributorRepository.save(contributor);
            } else {
                contributor = existing.get();
                // Bug 3069: update the namesort only if it's different than namesearch
                // TODO Perl: utf8toLatin1Transliterate($sort) (see SortText.mangle)
                if (!search.equals(sort)) {
                    contributor.setNamesort(sort);
                    contributor = contributorRepository.save(contributor);
                }
            }

            contributors.add(contributor);
        }

        return contributors;
    }

    /**
     * Perl: Slim::Schema _mergeAndCreateContributors
     *
     * @param isCompilation null = no COMPILATION tag, otherwise the parsed tag value
     * @return role name → contributors, like Perl's %contributors
     */
    public Map<String, List<Contributor>> mergeAndCreateContributors(TrackTags tags, Boolean isCompilation) {
        // Bug: 2317 & 2638
        //
        // Bring back the TRACKARTIST role.
        //
        // If the user has not explictly set a compilation flag, _and_ the user
        // has explict album artist(s) set, make the artist(s) tags become
        // TRACKARTIST contributors for this track.
        boolean artistIsTrackArtist = !Boolean.TRUE.equals(isCompilation)
                && !values(tags, "ARTIST").isEmpty() && !values(tags, "ALBUMARTIST").isEmpty();
        if (artistIsTrackArtist) {
            log.debug("-- Contributor '{}' of role 'ARTIST' transformed to role 'TRACKARTIST'", values(tags, "ARTIST"));
        }

        Map<String, List<Contributor>> contributors = new LinkedHashMap<>();

        for (String tag : ContributorRole.contributorRoles()) {

            // the tags the role reads: the artist's as the track artist's (Bug: 6507 - with any ARTISTSORT tag)
            String from = tag;
            if (artistIsTrackArtist && tag.equals("ARTIST")) continue;
            if (artistIsTrackArtist && tag.equals("TRACKARTIST")) from = "ARTIST";

            // Bug 17322, strip leading/trailing spaces from name — values() gives them trimmed
            List<String> contributor = values(tags, from);
            if (contributor.isEmpty()) continue;

            // Is ARTISTSORT/TSOP always right for non-artist contributors? I think so.
            contributors.computeIfAbsent(tag, k -> new ArrayList<>()).addAll(add(
                    contributor,
                    values(tags, "MUSICBRAINZ_" + tag + "_ID"),
                    values(tags, from + "SORT")));

            log.debug("-- Track has contributor '{}' of role '{}'", contributor, tag);
        }

        // Bug 15553, Primary contributor can only be Album Artist or Artist,
        // so only check for those roles and assign No Artist otherwise
        boolean foundContributor = !contributors.getOrDefault("ALBUMARTIST", List.of()).isEmpty()
                || !contributors.getOrDefault("ARTIST", List.of()).isEmpty();

        log.debug("-- Track has {} contributor(s)", contributors.size());

        // Create a singleton for "No Artist"
        if (!foundContributor) {
            contributors.computeIfAbsent("ARTIST", k -> new ArrayList<>()).add(unknownArtist());

            log.debug("-- Track has no artist");
        }

        return contributors;
    }

    /**
     * Perl: Slim::Schema _unknownArtist — the "No Artist" contributor in the server's language, created when it is
     * needed (update_or_create by namesearch). Looked up each time, not kept: Perl's cache lived one scan process, so
     * a new language counted at the next scan.
     */
    private Contributor unknownArtist() {
        String name = translations.serverLookup("NO_ARTIST");
        return contributorRepository.findByName(name).orElseGet(() -> {
            Contributor c = new Contributor();
            c.setName(name);
            c.setNamesort(sortText.ignoreCaseArticles(name));
            c.setNamesearch(SortText.ignoreCase(name, true));
            log.debug("-- Created NO ARTIST ({})", name);
            return contributorRepository.save(c);
        });
    }

    /**
     * Perl: Slim::Schema _createContributorRoleRelationships — the contributors of the track; its album takes them
     * from its tracks (AlbumSummary)
     */
    public void createContributorRoleRelationships(Map<String, List<Contributor>> contributors, Track track) {

        if (contributors.isEmpty()) {
            log.debug("Attempt to set empty contributor set for trackid={}", track.getId());
            return;
        }

        // Wipe track contributors for this track, this is necessary to handle
        // a changed track where contributors have been removed.  Current contributors
        // will be re-added by below
        contributorTrackRepository.deleteByTrack(track);
        contributorTrackRepository.flush();

        // Perl: UPDATE tracks SET primary_artist = ? — done by the caller before the track is saved

        // Unlike Perl: Perl walks the roles with "each %$contributors", i.e. in random hash order, and the first
        // contributor_track row is what tag 'a' shows. Java uses a fixed order with the performing artist first,
        // so compilation tracks show their own artist instead of "Various Artists".
        List<String> roleOrder = List.of("ARTIST", "TRACKARTIST", "BAND", "CONDUCTOR", "COMPOSER", "ALBUMARTIST");
        List<Map.Entry<String, List<Contributor>>> entries = new ArrayList<>(contributors.entrySet());
        entries.sort(Comparator.comparingInt(e -> roleOrder.indexOf(e.getKey())));

        for (Map.Entry<String, List<Contributor>> entry : entries) {
            int roleId = ContributorRole.typeToRole(entry.getKey());
            for (Contributor contributor : entry.getValue()) {
                // Perl: REPLACE INTO contributor_track (role, contributor, track)
                if (!contributorTrackRepository.existsByRoleAndContributorAndTrack(roleId, contributor, track)) {
                    ContributorTrack ct = new ContributorTrack();
                    ct.setRole(roleId);
                    ct.setContributor(contributor);
                    ct.setTrack(track);
                    contributorTrackRepository.save(ct);
                }
            }
        }
    }

    /**
     * Perl: Slim::Schema artistOnlyRoles (without additional roles) — the role ids that count as "artists":
     * ARTIST, ALBUMARTIST and every role whose &lt;role&gt;InArtists pref is set.
     *
     * @return sorted role ids, or null if all roles are wanted (no constraint needed)
     */
    private List<Integer> artistOnlyRoles() {
        Set<String> roles = new HashSet<>(List.of("ARTIST", "ALBUMARTIST"));
        roles.addAll(rolesInArtists());

        // If we're using all roles, don't bother with the constraint.
        if (roles.size() != ContributorRole.values().length) {
            return roles.stream().map(ContributorRole::typeToRole).sorted().toList();
        }

        return null;
    }

    /**
     * Perl: Queries.pm albumsQuery / _getTagDataForTracks — the roles of "the artist" of an album or track: the
     * given roles (see {@link #givenRoles}); else with useUnifiedArtistsList ARTIST, TRACKARTIST, ALBUMARTIST
     * (Bug 16791) and every role whose &lt;role&gt;InArtists pref is set; else all roles.
     *
     * @param given the roles a client asked for (Perl: role_id), null or empty: none
     * @return role ids (Perl: Slim::Schema::Contributor typeToRole)
     */
    public List<Integer> artistRoles(List<ContributorRole> given) {
        List<String> roles = new ArrayList<>();
        if (given(given)) {
            roles.addAll(givenRoles(given));
        } else if (useUnifiedArtistsList()) {
            roles.addAll(List.of("ARTIST", "TRACKARTIST", "ALBUMARTIST"));
            roles.addAll(rolesInArtists());
        } else {
            roles.addAll(ContributorRole.contributorRoles());
        }
        return roles.stream().map(ContributorRole::typeToRole).toList();
    }

    /**
     * Perl: Queries.pm artistsQuery — the roles of the artists list: the given roles (see {@link #givenRoles});
     * else with useUnifiedArtistsList Perl's artistOnlyRoles; else all roles.
     *
     * @param given the roles a client asked for (Perl: role_id), null or empty: none
     * @return role ids
     */
    public List<Integer> listedArtistRoles(List<ContributorRole> given) {
        if (given(given)) {
            return givenRoles(given).stream().map(ContributorRole::typeToRole).toList();
        }
        // Unlike Perl: Perl would join an undef list of artistOnlyRoles here (all roles shown); use all role ids
        List<Integer> roles = useUnifiedArtistsList() ? artistOnlyRoles() : null;
        return roles != null ? roles : ContributorRole.contributorRoles().stream().map(ContributorRole::typeToRole).toList();
    }

    /**
     * Perl: Queries.pm albumsQuery, tags aa/SS — the roles shown as the artists of an album: ARTIST, ALBUMARTIST and,
     * with useUnifiedArtistsList, every role whose &lt;role&gt;InArtists pref is set; the given roles at the head
     * of the list, each role only once.
     *
     * @param given the roles a client asked for (Perl: role_id), null or empty: none
     * @return role ids
     */
    public List<Integer> albumArtistsRoles(List<ContributorRole> given) {
        List<String> roles = new ArrayList<>(List.of("ARTIST", "ALBUMARTIST"));
        if (useUnifiedArtistsList()) roles.addAll(rolesInArtists());

        // when filtering by role, put that role at the head of the list if it wasn't in there yet
        if (given(given)) {
            roles.addAll(0, given.stream().map(Enum::name).toList());
            // Perl: reverse grep !($seen{$_}++), reverse @roles — keep the last occurrence
            List<String> reversed = new ArrayList<>(roles);
            Collections.reverse(reversed);
            roles = new ArrayList<>(new LinkedHashSet<>(reversed));
            Collections.reverse(roles);
        }
        return roles.stream().map(ContributorRole::typeToRole).toList();
    }

    /**
     * The roles given by a client; ALBUMARTIST alone also means ARTIST without useUnifiedArtistsList (Perl: treat
     * contributors for albums with only one ARTIST but no ALBUMARTIST the same).
     */
    private List<String> givenRoles(List<ContributorRole> given) {
        List<String> roles = new ArrayList<>(given.stream().map(Enum::name).toList());
        if (given.equals(List.of(ContributorRole.ALBUMARTIST)) && !useUnifiedArtistsList()) roles.add("ARTIST");
        return roles;
    }

    private static boolean given(List<ContributorRole> given) {
        return given != null && !given.isEmpty();
    }

    /** The artists list shows all artist roles in one list (Perl: useUnifiedArtistsList) */
    public boolean useUnifiedArtistsList() {
        return settings.get(LibrarySettings.AREA).browse().unifiedArtistsList();
    }

    /** The further roles the user wants to see among the artists, in the order of the roles (Perl: <role>InArtists) */
    public List<String> rolesInArtists() {
        Set<ContributorRole> wanted = settings.get(LibrarySettings.AREA).browse().rolesInArtists();
        return ContributorRole.contributorRoles().stream()
                .filter(role -> wanted.contains(ContributorRole.valueOf(role))).toList();
    }

    /** Perl: Slim::Schema->variousArtistsObject — the "Various Artists" contributor, if it exists */
    public Optional<Contributor> variousArtistsObject() {
        return contributorRepository.findByName(variousArtistsName());
    }

    /**
     * Perl: Slim::Music::Info::variousArtistString — the name of the artist of compilations: the setting, else
     * VARIOUSARTISTS in the language of the server
     */
    public String variousArtistsName() {
        return variousArtistsName(settings.get(LibrarySettings.AREA), settings.get(ServerSettings.AREA));
    }

    /** The name of the artist of compilations with these settings: the library's, else in the server's language */
    public String variousArtistsName(LibrarySettings library, ServerSettings server) {
        return library.library().variousArtistsName().map(String::strip).filter(name -> !name.isEmpty())
                .orElseGet(() -> translations.lookup(Language.of(server.text().language()), "VARIOUSARTISTS"));
    }

    /**
     * Perl: variousArtistsObject — "update it's name if the user has changed it": the contributor of the compilations
     * from the old name (of the setting, or of the language while there is none) to the new one; no rescan. If an
     * artist of the new name exists already, the compilations keep the old one until the next scan. The scanner calls
     * this: at once, or after the scan that runs (core.library.scan.LibraryScanner).
     */
    @Transactional
    public void renameVariousArtists(String from, String to) {
        if (from.equals(to)) return;
        if (contributorRepository.findByName(to).isPresent()) {
            log.warn("Various Artists: an artist named '{}' exists already, compilations keep '{}' until the next scan",
                    to, from);
            return;
        }
        contributorRepository.findByName(from).ifPresent(va -> {
            va.setName(to);
            va.setNamesort(sortText.ignoreCaseArticles(to));
            va.setNamesearch(SortText.ignoreCase(to, true));
            contributorRepository.save(va);
            log.info("Various Artists renamed: '{}' -> '{}'", from, to);
        });
    }

    /** The first album artist, null without */
    public static Contributor albumArtist(Map<String, List<Contributor>> contributors) {
        List<Contributor> albumArtists = contributors.getOrDefault("ALBUMARTIST", List.of());
        return albumArtists.isEmpty() ? null : albumArtists.getFirst();
    }

    /** Perl: my $artist = $contributors->{ARTIST} || $contributors->{TRACKARTIST}; $artist->[0] */
    public static Contributor trackPrimaryArtist(Map<String, List<Contributor>> contributors) {
        List<Contributor> artist = contributors.get("ARTIST");
        if (artist == null) artist = contributors.get("TRACKARTIST");
        return artist != null && !artist.isEmpty() ? artist.get(0) : null;
    }

    /**
     * The values of a tag read for the contributors, trimmed, without empty ones. Unlike Perl: Perl's truth also drops
     * the value "0" (an artist named "0" is kept now).
     */
    private static List<String> values(TrackTags tags, String tag) {
        return CONTRIBUTOR_TAGS.contains(tag) ? tags.allTrimmed(tag) : List.of();
    }
}
