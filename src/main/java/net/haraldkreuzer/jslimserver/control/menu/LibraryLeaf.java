package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode.TrackEntry;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.control.dispatch.TrackTags;
import net.haraldkreuzer.jslimserver.control.dispatch.PerlUtils;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The keys of a track item of a feed of My Music, as XMLBrowser shows them for an audio item reached by its item_id
 * (Perl: the titles_loop / playlisttracks_loop entry of the track with what _tracks, _playlistTracks and _bmf add to
 * it: ct, secs, duration as m:ss, discc, fs, hasMetadata, name, type, playall, play_index, name2, image).
 */
@Component
class LibraryLeaf {

    private final TrackTags trackTags;

    LibraryLeaf(TrackTags trackTags) {
        this.trackTags = trackTags;
    }

    /** The keys of the item, in the order of the feed */
    Map<String, Object> fields(JiveItem item) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (item.source() instanceof BrowseNode.UrlEntry u) {
            // Perl: Slim::Formats::XML _parseOPMLOutline — url, value (the url), type and the attributes (icon)
            fields.put("url", u.url());
            fields.put("value", u.url());
            fields.put("type", item.type());
            if (item.icon() != null) fields.put("icon", item.icon());
            // Perl: the other attributes of the outline — mapAttributes shows description, bitrate, genre
            if (u.info() != null) {
                if (u.info().description() != null) fields.put("description", u.info().description());
                if (u.info().bitrate() > 0) fields.put("bitrate", u.info().bitrate());
                if (u.info().genre() != null) fields.put("genre", u.info().genre());
                if (u.info().homepage() != null) fields.put("homepage", u.info().homepage());
            }
            return fields;
        }
        if (!(item.source() instanceof TrackEntry t)) return fields;

        if (item.list() instanceof LibraryRef.Folder) {
            // Perl: _bmf — the folder_loop entry (tags cdus) with what _bmf adds
            fields.put("id", t.trackId());
            fields.put("filename", item.name());
            fields.put("type", "audio");
            fields.put("url", t.url());
            if (t.sortKey() != null) fields.put("textkey", t.sortKey());
            fields.put("name", item.name());
            fields.put("playall", 1);
            fields.put("itemActions", item.itemActions().perl());
            if (t.image() instanceof Image.Cover c) {
                fields.put("coverid", c.coverId());
                fields.put("image", "music/" + c.coverId() + "/cover");
                fields.put("artwork_track_id", c.coverId());
            }
            if (item.favoritesUrl() != null) fields.put("favorites_url", item.favoritesUrl());
            return fields;
        }

        boolean playlistTracks = item.list() instanceof LibraryRef.PlaylistTracks;
        boolean addAlbum = item.list().filter().albumId() == null;
        String tags = playlistTracks ? "dtuxgaliqykorfcJK" : "dtuxgaAsSliqyorf" + (addAlbum ? "cJK" : "");
        TrackList.Track track = trackTags.tracks(List.of(t.trackId()), tags).get(t.trackId());
        if (track != null) fields.putAll(trackTags.songData(track, tags));

        // Map a few items that get different tags to those expected for TitleFormatter
        fields.put("ct", fields.get("type"));
        Object secs = fields.get("duration");
        if (PerlUtils.isTrue(secs)) {
            double s = PerlUtils.toNumber(secs);
            fields.put("secs", secs);
            fields.put("duration", String.format("%d:%02d", (long) (s / 60), (long) s % 60));
        }
        if (fields.get("disccount") != null) fields.put("discc", fields.remove("disccount"));
        fields.put("fs", fields.get("filesize"));
        fields.put("hasMetadata", "track");
        fields.put("name", item.name());
        if (item.name2() != null) fields.put("name2", item.name2());
        fields.put("type", "audio");
        fields.put("playall", 1);
        if (t.listIndex() != null) fields.put("play_index", t.listIndex());
        if (item.artworkTrackId() != null) fields.put("artwork_track_id", item.artworkTrackId());
        if (item.image() != null) fields.put("image", item.image());
        return fields;
    }
}
