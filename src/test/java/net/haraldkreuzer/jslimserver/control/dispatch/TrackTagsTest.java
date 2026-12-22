package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.playback.RemoteTitles;
import net.haraldkreuzer.jslimserver.core.library.Named;
import net.haraldkreuzer.jslimserver.core.library.TrackList;
import net.haraldkreuzer.jslimserver.core.library.entity.ContributorRole;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.library.entity.TrackTagRow;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The tags of a track in the LMS form (Perl: Queries.pm _songDataFromHash, _songData of a RemoteTrack). */
class TrackTagsTest {

    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final RemoteTitles remoteTitles = new RemoteTitles(remoteTracks, TestProtocols.HANDLERS, event -> { });
    private final TrackTags tags = new TrackTags(null, TestTexts.TRANSLATIONS, remoteTitles);

    private static TrackTagRow row(Integer tracknum, Double secs, String cover, Boolean compilation, Float replayGain) {
        return new TrackTagRow(7, "Meds", "meds", 30L, secs, tracknum, 2006, "flc", null, null, 1000L, cover,
                null, null, null, 44100, 2, 16, "file:///meds.flac", null, false, "ab9d3250", replayGain, null, null,
                null, null, "Placebo", 528L, "Meds", "meds", null, "ab9d3250", compilation, null);
    }

    /** Perl: _songData of a track object — the remote flag x only for a remote track */
    @Test
    void theTagsOfATrackObjectKeepXOnlyForARemoteTrack() {
        Track local = new Track();
        local.setRemote(false);
        Track remote = new Track();
        remote.setRemote(true);

        assertThat(TrackTags.objectTags("axd", local)).isEqualTo("ad");
        assertThat(TrackTags.objectTags("axd", remote)).isEqualTo("axd");
        assertThat(TrackTags.objectTags(null, local)).isNull();
    }

    @Test
    void integersBecomeStringsFloatsStayNumbers() {
        TrackList.Track data = new TrackList.Track(row(1, 175.386, "1", false, -6.5f), Map.of(), List.of(), List.of());

        Map<String, Object> hash = tags.songData(data, "tdyTYjCxe");

        assertThat(hash).containsEntry("id", 7L).containsEntry("title", "Meds")
                .containsEntry("tracknum", "1").containsEntry("duration", 175.386).containsEntry("year", "2006")
                .containsEntry("samplerate", "44100").containsEntry("replay_gain", -6.5f)
                .containsEntry("coverart", "1").containsEntry("compilation", "0").containsEntry("remote", "0")
                .containsEntry("album_id", "30");
    }

    @Test
    void missingValuesAreLeftOut() {
        TrackList.Track data = new TrackList.Track(row(null, null, "0", null, null), Map.of(), List.of(), List.of());

        assertThat(tags.songData(data, "tdYgB")).containsOnlyKeys("id", "title");
    }

    @Test
    void anArtistBesideTheAlbumArtistIsTheTrackArtistAlsoForALaterS() {
        Map<ContributorRole, List<Named>> artists = new LinkedHashMap<>();
        artists.put(ContributorRole.ALBUMARTIST, List.of(new Named(1, "Various")));
        artists.put(ContributorRole.ARTIST, List.of(new Named(528, "Placebo")));
        TrackList.Track data = new TrackList.Track(row(1, 1.0, "0", false, null), artists, List.of(), List.of());

        assertThat(tags.songData(data, "AS")).containsEntry("trackartist", "Placebo")
                .containsEntry("trackartist_ids", "528");
        // Perl changes the hash at tag A: an S before it does not see the track artist ids
        assertThat(tags.songData(data, "SA")).containsEntry("trackartist", "Placebo")
                .doesNotContainKey("trackartist_ids");
    }

    @Test
    void theArtistsOfARoleAreJoinedTheIdsWithCommaSpace() {
        Map<ContributorRole, List<Named>> artists = Map.of(ContributorRole.ARTIST,
                List.of(new Named(1, "Simon"), new Named(2, "Garfunkel")));
        TrackList.Track data = new TrackList.Track(row(1, 1.0, "0", false, null), artists,
                List.of(new Named(3, "Folk"), new Named(4, "Pop")), List.of("one", "two"));

        assertThat(tags.songData(data, "ASGPk")).containsEntry("artist", "Simon, Garfunkel")
                .containsEntry("artist_ids", "1, 2").containsEntry("genres", "Folk, Pop")
                .containsEntry("genre_ids", "3, 4").containsEntry("comment", "one / two");
        // with tag AA the names are joined with a comma only
        assertThat(tags.songData(data, "AA")).containsEntry("artist", "Simon,Garfunkel");
    }

    @Test
    void tagsAsDetailsOfTheTrackList() {
        assertThat(TrackTags.details("gald")).containsExactlyInAnyOrder(TrackList.Detail.GENRE,
                TrackList.Detail.ARTIST, TrackList.Detail.ALBUM);
        assertThat(TrackTags.details("CC")).isEmpty();
        assertThat(TrackTags.details("ASGk")).containsExactlyInAnyOrder(TrackList.Detail.ARTISTS,
                TrackList.Detail.GENRES, TrackList.Detail.COMMENTS);
    }

    private static final String SWR3 = "https://liveradio.swr.de/sw282p3/swr3/play.mp3";

    @Test
    void aStationAnswersLikeARemoteTrackOfTheLms() {
        // LMS 8.3.0, playlist play <SWR3> without a title (WP12b): the ICY title split, the icy-name as remote_title
        RemoteEntry station = RemoteEntry.of(SWR3);
        remoteTitles.streamOpened(SWR3, "SWR3", "mp3", 128_000);
        remoteTitles.titleChanged(PlayerId.of("00:04:20:2b:05:91"), SWR3, "Felix Jaehn & Shouse - Walk with me");

        Map<String, Object> hash = tags.remoteSongData(station, "ABdejJKlrStTuxyNo");

        assertThat(hash.get("id")).isInstanceOf(String.class);
        assertThat(hash).containsEntry("title", "Walk with me").containsEntry("artist", "Felix Jaehn & Shouse")
                .containsEntry("remote_title", "SWR3").containsEntry("type", "MP3 Radio").containsEntry("remote", 1)
                .containsEntry("duration", "0").containsEntry("coverart", "0").containsEntry("year", "0")
                .containsEntry("artwork_url", "html/images/radio.png").containsEntry("url", station.url())
                .containsKey("bitrate").doesNotContainKey("album");
        assertThat(hash.get("bitrate").toString()).startsWith("128").endsWith(" CBR");
    }

    @Test
    void anExternalImageGoesThroughTheImageProxy() {
        // Perl: _songData, proxiedImage for K; here every external image (SqueezePlay cannot load https)
        RemoteEntry station = new RemoteEntry(SWR3, "SWR3", "https://x.org/logo.png", 0);

        assertThat(tags.remoteSongData(station, "K"))
                .containsEntry("artwork_url", "/imageproxy/https%3A%2F%2Fx.org%2Flogo.png/image.png");
    }

    @Test
    void theTitleOfTheCommandStaysTheRemoteTitle_beforeTheFirstIcyTitleTheIcyName() {
        // LMS 8.3.0, playlist play <SWR3> "SWR3 Test": title = icy-name (current title), remote_title = the given title
        remoteTitles.streamOpened(SWR3, "SWR3", "mp3", 128_000);

        Map<String, Object> hash = tags.remoteSongData(new RemoteEntry(SWR3, "SWR3 Test", null, 0), "aN");

        assertThat(hash).containsEntry("title", "SWR3").containsEntry("remote_title", "SWR3 Test")
                .doesNotContainKey("artist");
    }

    @Test
    void onlyATitleWithExactlyOneDashIsSplit() {
        // Perl: HTTP getMetadataFor — scalar @dashes == 1
        remoteTitles.titleChanged(PlayerId.of("00:04:20:2b:05:91"), SWR3, "A - B - C");
        assertThat(tags.remoteSongData(RemoteEntry.of(SWR3), "a")).containsEntry("title", "A - B - C")
                .doesNotContainKey("artist");
    }

    @Test
    void aStationNotOpenedYetHasNoType() {
        // Java knows the content type once the stream was open; the LMS scans the URL when it is added
        assertThat(tags.remoteSongData(new RemoteEntry(SWR3, "SWR3", null, 0), "o")).doesNotContainKey("type");
    }

    @Test
    void aBitrateNotKnownIsZero() {
        // Perl: RemoteTrack prettyBitRate (LMS 8.3.0: "bitrate": "0")
        assertThat(tags.remoteSongData(RemoteEntry.of(SWR3), "r")).containsEntry("bitrate", "0");
        assertThat(tags.remoteSongData(RemoteEntry.of("linein:1"), "r")).containsEntry("bitrate", "0");
    }

    @Test
    void theCoveridOfARemoteEntryIsItsId() {
        // Perl: RemoteTrack coverid { $_[0]->id } (LMS 8.3.0: remoteMeta and the Line In of linein_check.py)
        Map<String, Object> hash = tags.remoteSongData(RemoteEntry.of("linein:1"), "cx");
        assertThat(hash.get("coverid")).isEqualTo(hash.get("id"));
    }

    @Test
    void theStationNameOnlyForAStreamWithoutDuration() {
        // Perl: _songData tag N — only if !$track->secs
        RemoteEntry live = new RemoteEntry("http://radio.example/live", "Live", null, 0);
        RemoteEntry episode = new RemoteEntry("http://radio.example/episode.mp3", "Episode", null, 1800);

        assertThat(tags.remoteSongData(live, "N")).containsEntry("remote_title", "Live");
        assertThat(tags.remoteSongData(episode, "N")).doesNotContainKey("remote_title");
    }

    @Test
    void theLineInHasNoImage() {
        // Perl: the LineIn handler has no getMetadataFor — the LMS 8.3.0 sends no artwork_url
        RemoteEntry lineIn = new RemoteEntry("linein:1", "Line In", null, 0);
        // without metadata of the handler the type is the content type of the input (LMS 8.3.0: "src")
        assertThat(tags.remoteSongData(lineIn, "KxNo")).doesNotContainKey("artwork_url")
                .doesNotContainKey("remote_title").containsEntry("title", "Line In").containsEntry("remote", 1)
                .containsEntry("type", "src");
    }

    @Test
    void theBackupAlarmIsASoundOfTheServer_withTheIconOfTheSounds() {
        // Perl: Sounds ProtocolHandler getMetadataFor — cover and icon of the plugin (LMS 8.3.0 status)
        RemoteEntry sound = new RemoteEntry("tone://backup", "Backup Alarm", null, 0);
        assertThat(tags.remoteSongData(sound, "Ko"))
                .containsEntry("artwork_url", "html/images/sounds.png")
                .containsEntry("type", "MP3").containsEntry("title", "Backup Alarm");
    }
}
