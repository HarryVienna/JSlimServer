package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** The titles of remote URLs (Perl: Music::Info %currentTitles, setCurrentTitle; HTTP parseHeaders, bug 7979). */
class RemoteTitlesTest {

    private static final String SWR3 = "https://liveradio.swr.de/sw282p3/swr3/play.mp3";
    private static final PlayerId RADIO = PlayerId.of("00:04:20:2b:05:91");

    private final RemoteTracks remoteTracks = new RemoteTracks();
    private final List<Object> published = new CopyOnWriteArrayList<>();
    private final RemoteTitles titles = new RemoteTitles(remoteTracks, TestProtocols.HANDLERS, published::add);

    @Test
    void aTitleNewForTheUrlIsPublished() {
        // Perl bug 17174: the other players that play the URL are told it (SharedStreamTitles in core.player)
        assertThat(titles.titleChanged(RADIO, SWR3, "Foreigner - Urgent")).isTrue();

        assertThat(published).containsExactly(new RemoteTitles.TitleChanged(RADIO, SWR3, "Foreigner - Urgent"));
    }

    @Test
    void aTitleTheUrlHasAlreadyIsNotNew() {
        // Perl: setCurrentTitle tells only if getCurrentTitle differs — the second player of a station gets it once
        assertThat(titles.titleChanged(RADIO, SWR3, "Foreigner - Urgent")).isTrue();
        assertThat(titles.titleChanged(PlayerId.of("00:04:20:00:00:02"), SWR3, "Foreigner - Urgent")).isFalse();
        assertThat(published).hasSize(1);
    }

    @Test
    void theIcyNameIsTheTitleOfAnEntryWithoutOneOrWithTheUrlAsTitle() {
        // Perl: HTTP parseHeaders, bug 7979
        RemoteEntry plain = RemoteEntry.of(SWR3);
        titles.streamOpened(SWR3, "SWR3", "mp3", 128_000);
        assertThat(titles.title(plain)).isEqualTo("SWR3");
        assertThat(titles.currentTitle(plain)).isEqualTo("SWR3");
        // a title given with the entry stays
        assertThat(titles.title(new RemoteEntry(SWR3, "SWR3 Test", null, 0))).isEqualTo("SWR3 Test");

        String url = "http://radio.example/live";
        remoteTracks.updateOrCreate(url).setTitle("Meine Station");
        titles.streamOpened(url, "Station", "aac", 0);
        assertThat(titles.title(RemoteEntry.of(url))).isEqualTo("Meine Station");
    }

    @Test
    void theTrackOfAnEntry_askingForItChangesNothing() {
        RemoteEntry first = new RemoteEntry(SWR3, "SWR3", "/logo.png", 0);
        RemoteEntry second = new RemoteEntry(SWR3, "Radio", null, 0);
        titles.entered(first);
        titles.entered(second);

        assertThat(titles.track(first)).isSameAs(titles.track(second)).isSameAs(remoteTracks.fetch(SWR3));
        // the title of the last one that came into a queue; the image it did not bring stays
        assertThat(titles.track(first).getTitle()).isEqualTo("Radio");
        assertThat(titles.track(first).getImage()).isEqualTo("/logo.png");
    }

    @Test
    void aTrackThatDroppedOutIsKnownAgainFromItsEntry() {
        RemoteEntry entry = new RemoteEntry(SWR3, "SWR3", "/logo.png", 0);
        titles.entered(entry);
        for (int i = 0; i < 500; i++) remoteTracks.updateOrCreate("http://radio.example/" + i);
        assertThat(remoteTracks.fetch(SWR3)).isNull();

        assertThat(titles.track(entry).getTitle()).isEqualTo("SWR3");
        assertThat(titles.track(entry).getImage()).isEqualTo("/logo.png");
    }

    @Test
    void onlyTheLast64UrlsKeepTheirCurrentTitle() {
        for (int i = 0; i <= RemoteTitles.CAPACITY; i++) titles.titleChanged(RADIO, "http://radio.example/" + i, "T" + i);

        assertThat(titles.currentTitle(RemoteEntry.of("http://radio.example/0"))).isEqualTo("http://radio.example/0");
        assertThat(titles.currentTitle(RemoteEntry.of("http://radio.example/64"))).isEqualTo("T64");
    }

    @Test
    void theBitrateStaysWithTheUrl() {
        assertThat(titles.metadata(RemoteEntry.of(SWR3)).orElseThrow().bitrate()).isNull();

        titles.streamOpened(SWR3, "SWR3", "mp3", 128_000);
        // opened again by a server of the station that does not tell it
        titles.streamOpened(SWR3, "SWR3", "mp3", 0);
        assertThat(titles.metadata(RemoteEntry.of(SWR3)).orElseThrow().bitrate()).isEqualTo(128_000);
    }

    @Test
    void theMetadataOfAStreamFromItsHandler() {
        // Perl: HTTP getMetadataFor — LMS 8.3.0: "MP3 Radio", the radio icon
        titles.streamOpened(SWR3, "SWR3", "mp3", 128_000);
        titles.titleChanged(RADIO, SWR3, "Felix Jaehn & Shouse - Walk with me");

        assertThat(titles.metadata(RemoteEntry.of(SWR3))).hasValueSatisfying(meta -> {
            assertThat(meta.artist()).isEqualTo("Felix Jaehn & Shouse");
            assertThat(meta.title()).isEqualTo("Walk with me");
            assertThat(meta.type()).isEqualTo("MP3 Radio");
            assertThat(meta.cover()).isEqualTo("html/images/radio.png");
            assertThat(meta.bitrate()).isEqualTo(128_000);
        });
        assertThat(titles.metadata(RemoteEntry.of("linein:1"))).isEmpty();
    }
}
