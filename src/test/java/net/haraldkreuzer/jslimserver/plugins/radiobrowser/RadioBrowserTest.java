package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import com.sun.net.httpserver.HttpServer;
import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The radio directory against a stand-in for the API of radio-browser.info */
class RadioBrowserTest {

    private static final String STATIONS = """
            [{"stationuuid":"u-swr3","name":" SWR3 ","url":"http://swr3/playlist.m3u","url_resolved":"http://swr3/live.mp3",
              "favicon":"https://swr3/icon.png","countrycode":"DE","codec":"MP3","bitrate":128,"hls":0},
             {"stationuuid":"u-hls","name":"Only HLS","url":"http://hls/live.m3u8","url_resolved":"http://hls/live.m3u8",
              "favicon":"","countrycode":"DE","codec":"AAC","bitrate":96,"hls":1},
             {"stationuuid":"u-plain","name":"Plain","url":"http://plain/stream","url_resolved":"",
              "favicon":"not-a-url","countrycode":"AT","codec":"MP3","bitrate":0,"hls":0}]""";

    @TempDir
    Path prefs;

    private HttpServer api;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private RadioBrowserClient client;
    private SettingsStore store;

    @BeforeEach
    void setUp() throws IOException {
        api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path + (exchange.getRequestURI().getQuery() != null ? "?" + exchange.getRequestURI().getQuery() : "")
                    + " UA=" + exchange.getRequestHeaders().getFirst("User-Agent"));
            String body = switch (path) {
                case "/json/tags" -> "[{\"name\":\"pop\",\"stationcount\":900},{\"name\":\"rare\",\"stationcount\":3}]";
                case "/json/countries" -> "[{\"name\":\"Germany\",\"iso_3166_1\":\"DE\",\"stationcount\":6000}]";
                case "/json/url/u-swr3" -> "{\"ok\":\"true\",\"url\":\"http://swr3/live.mp3\"}";
                default -> path.startsWith("/json/stations") ? STATIONS : "[]";
            };
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        api.start();
        URI dead = URI.create("http://127.0.0.1:9/");          // nothing listens: the client takes the next server
        URI live = URI.create("http://127.0.0.1:" + api.getAddress().getPort() + "/");
        client = new RadioBrowserClient(servers(dead, live));
        store = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), e -> { });
    }

    /** The directory's servers: these instead of the ones in DNS */
    private static RadioBrowserServers servers(URI... found) {
        RadioBrowserServers servers = mock(RadioBrowserServers.class);
        when(servers.find()).thenReturn(List.of(found));
        return servers;
    }

    @AfterEach
    void tearDown() {
        api.stop(0);
    }

    @Test
    void stationsComeFromAServerThatAnswersWithTheirResolvedUrl() {
        List<RadioBrowserClient.Station> stations = client.topClick(100, true);

        assertThat(stations).extracting(RadioBrowserClient.Station::name).containsExactly("SWR3", "Only HLS", "Plain");
        assertThat(stations.getFirst().url()).isEqualTo("http://swr3/live.mp3");
        assertThat(stations.get(2).url()).isEqualTo("http://plain/stream");        // no url_resolved: url
        assertThat(stations.get(1).hls()).isTrue();
        assertThat(requests).singleElement().satisfies(r -> assertThat(r)
                .startsWith("/json/stations/topclick?hidebroken=true&limit=100").endsWith("UA=JSlimServer/1.0"));
    }

    @Test
    void anAnswerIsKeptSoTheMenusDoNotAskAgainForEachLevel() {
        client.search("bayern 3", 50, true);
        client.search("bayern 3", 50, true);

        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst()).contains("name=bayern+3");
    }

    @Test
    void theStreamUrlOfAStationSeenInAListNeedsNoQuestion_anotherIsAskedByItsUuid() {
        client.topClick(10, true);
        requests.clear();

        assertThat(client.streamUrl("u-swr3")).contains("http://swr3/live.mp3");
        assertThat(requests).isEmpty();

        RadioBrowserClient fresh = new RadioBrowserClient(
                servers(URI.create("http://127.0.0.1:" + api.getAddress().getPort() + "/")));
        assertThat(fresh.streamUrl("u-plain")).contains("http://plain/stream");
        assertThat(requests).anySatisfy(r -> assertThat(r).startsWith("/json/stations/byuuid?uuids=u-plain"));
    }

    /** A station that moved plays again: its stream URL is asked anew once it is older than the lists */
    @Test
    void aStreamUrlSeenLongAgoIsAskedAgain() {
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1_000_000L);
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
        };
        RadioBrowserClient timed = new RadioBrowserClient(
                servers(URI.create("http://127.0.0.1:" + api.getAddress().getPort() + "/")), clock);
        timed.topClick(10, true);
        requests.clear();

        now.addAndGet(java.time.Duration.ofMinutes(11).toMillis());
        assertThat(timed.streamUrl("u-swr3")).contains("http://swr3/live.mp3");
        assertThat(requests).anySatisfy(r -> assertThat(r).startsWith("/json/stations/byuuid?uuids=u-swr3"));
    }

    /**
     * Servers that fail slowly are not all asked one after the other: after 10 seconds the directory counts as not
     * reachable (a station played from a favorite asks it, and the player waits)
     */
    @Test
    void slowFailingServersAreGivenUpAfterTenSeconds() throws IOException {
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1_000_000L);
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
        };
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<String> asked = new CopyOnWriteArrayList<>();
        slow.createContext("/", exchange -> {
            asked.add(exchange.getRequestURI().getPath());
            now.addAndGet(6_000);          // as long as the timeout of one server
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        slow.start();
        try {
            URI server = URI.create("http://127.0.0.1:" + slow.getAddress().getPort() + "/");
            RadioBrowserClient timed = new RadioBrowserClient(servers(server, server, server, server), clock);

            assertThatThrownBy(() -> timed.topClick(10, true)).isInstanceOf(IllegalStateException.class);
            assertThat(asked).hasSize(2);
        } finally {
            slow.stop(0);
        }
    }

    @Test
    void theProtocolPlaysTheCurrentStreamUrlOfTheStation() {
        client.topClick(10, true);
        RadioBrowserProtocol protocol = new RadioBrowserProtocol(client, TestTexts.TRANSLATIONS);

        assertThat(protocol.protocols()).containsExactly("radiobrowser");
        assertThat(protocol.isRemote()).isTrue();
        assertThat(protocol.fetchUrl("radiobrowser://u-swr3")).isEqualTo("http://swr3/live.mp3");
    }

    @Test
    void theMenuHasSearchListsAndFacets_hlsStationsAreLeftOut() {
        store.update(RadioBrowserSettings.AREA, s -> s.withCountry(Optional.of("at")));
        BrowseNode.Folder menu = new RadioBrowserMenu(client, store).menu(new MenuContext(null, false));

        assertThat(menu.items()).extracting(BrowseNode::title).containsExactly(
                MenuText.token("PLUGIN_RADIOBROWSER_SEARCH"), MenuText.token("PLUGIN_RADIOBROWSER_POPULAR"),
                MenuText.token("PLUGIN_RADIOBROWSER_MY_COUNTRY"),
                MenuText.token("PLUGIN_RADIOBROWSER_BY_COUNTRY"), MenuText.token("PLUGIN_RADIOBROWSER_BY_GENRE"),
                MenuText.token("PLUGIN_RADIOBROWSER_BY_LANGUAGE"));
        assertThat(requests).isEmpty();                          // nothing read before a list is opened

        List<BrowseNode> popular = ((BrowseNode.Lazy) menu.items().get(1)).items().get();
        assertThat(popular).hasSize(2);
        BrowseNode.UrlEntry swr3 = (BrowseNode.UrlEntry) popular.getFirst();
        assertThat(swr3.url()).isEqualTo("radiobrowser://u-swr3");
        assertThat(swr3.image()).isEqualTo(new Image.Url("https://swr3/icon.png"));
        assertThat(((BrowseNode.UrlEntry) popular.get(1)).image())                    // no http favicon: the radio
                .isEqualTo(new Image.Icon("plugins/RadioBrowser/html/images/radio.png"));

        ((BrowseNode.Lazy) menu.items().get(2)).items().get();
        assertThat(requests).anySatisfy(r -> assertThat(r).startsWith("/json/stations/bycountrycodeexact/AT"));

        List<BrowseNode> genres = ((BrowseNode.Lazy) menu.items().get(4)).items().get();
        assertThat(genres).extracting(BrowseNode::title).containsExactly(MenuText.text("pop"));   // "rare" has too few

        List<BrowseNode> found = ((BrowseNode.Search) menu.items().getFirst()).results().apply("swr");
        assertThat(found).hasSize(2);
    }

    @Test
    void aDirectoryThatCannotBeReachedShowsALine() {
        RadioBrowserClient unreachable = new RadioBrowserClient(servers(URI.create("http://127.0.0.1:9/")));
        BrowseNode.Folder menu = new RadioBrowserMenu(unreachable, store).menu(new MenuContext(null, false));

        List<BrowseNode> popular = ((BrowseNode.Lazy) menu.items().get(1)).items().get();

        assertThat(popular).containsExactly(new BrowseNode.Text(MenuText.token("PLUGIN_RADIOBROWSER_UNREACHABLE")));
    }

    @Test
    void theCountryOfMyCountryIsTheSettingElseTheServers() {
        assertThat(RadioBrowserSettings.DEFAULTS.withCountry(Optional.of("at")).countryOrServers()).contains("AT");
    }
}
