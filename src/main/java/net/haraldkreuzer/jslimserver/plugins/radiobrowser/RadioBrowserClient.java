package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * The JSON API of radio-browser.info (https://api.radio-browser.info/): the servers
 * from DNS ({@link RadioBrowserServers}), one at random, the next one when it fails;
 * a speaking User-Agent as the operator asks; the answers kept for a while (the menus ask again on every level); the
 * stream URLs of the stations seen, for the protocol handler, as long as the lists (a station that moved plays again
 * once its URL is asked anew).
 */
@Component
@ConditionalOnPlugin(value = RadioBrowserPlugin.ID, enabledByDefault = RadioBrowserPlugin.ENABLED_BY_DEFAULT)
public class RadioBrowserClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(RadioBrowserClient.class);

    private static final String USER_AGENT = "JSlimServer/1.0";
    private static final Duration TIMEOUT = Duration.ofSeconds(6);
    /** how long one question may take over all servers: a station played from a favorite asks, the player waits */
    private static final Duration LIMIT = Duration.ofSeconds(10);
    /** how long an answer is kept: the lists of the directory change slowly, the menus ask for each level */
    private static final Duration KEEP = Duration.ofMinutes(10);
    private static final int MAX_KEPT = 300;
    private static final Duration SERVERS_KEEP = Duration.ofHours(1);

    /** A station as the menus need it */
    public record Station(String uuid, String name, String url, String favicon, String countryCode, String codec,
                          int bitrate, boolean hls, String tags, String language, String homepage) {
    }

    /** An entry of the lists of countries, genres (tags) and languages */
    public record Facet(String name, String code, int stationCount) {
    }

    private record Kept(long until, JsonNode value) {
    }

    private record KnownUrl(long until, String url) {
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final RadioBrowserServers discovery;
    private final Map<String, Kept> kept = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Kept> eldest) {
            return size() > MAX_KEPT;
        }
    });
    /** the stream URL of each station seen in a list, for as long as an answer is kept: the protocol plays from it */
    private final Map<String, KnownUrl> streamUrls = new ConcurrentHashMap<>();
    private final Clock clock;

    private volatile List<URI> servers = List.of();
    private volatile long serversUntil;

    @Autowired
    public RadioBrowserClient(RadioBrowserServers discovery) {
        this(discovery, Clock.systemUTC());
    }

    RadioBrowserClient(RadioBrowserServers discovery, Clock clock) {
        this.discovery = discovery;
        this.clock = clock;
    }

    // =================================================================================================================
    // the lists
    // =================================================================================================================

    public List<Station> search(String name, int limit, boolean hideBroken) {
        return stations("/json/stations/search", Map.of("name", name, "order", "clickcount", "reverse", "true",
                "limit", String.valueOf(limit), "hidebroken", String.valueOf(hideBroken)));
    }

    public List<Station> topClick(int limit, boolean hideBroken) {
        return stations("/json/stations/topclick", Map.of("limit", String.valueOf(limit),
                "hidebroken", String.valueOf(hideBroken)));
    }

    public List<Station> byCountry(String countryCode, int limit, boolean hideBroken) {
        return stations("/json/stations/bycountrycodeexact/" + segment(countryCode), byClicks(limit, hideBroken));
    }

    public List<Station> byTag(String tag, int limit, boolean hideBroken) {
        return stations("/json/stations/bytagexact/" + segment(tag), byClicks(limit, hideBroken));
    }

    public List<Station> byLanguage(String language, int limit, boolean hideBroken) {
        return stations("/json/stations/search", Map.of("language", language, "languageExact", "true",
                "order", "clickcount", "reverse", "true", "limit", String.valueOf(limit),
                "hidebroken", String.valueOf(hideBroken)));
    }

    public List<Facet> countries(boolean hideBroken) {
        return facets("/json/countries", "iso_3166_1", hideBroken, 300);
    }

    public List<Facet> tags(boolean hideBroken) {
        return facets("/json/tags", null, hideBroken, 300);
    }

    public List<Facet> languages(boolean hideBroken) {
        return facets("/json/languages", "iso_639", hideBroken, 150);
    }

    /**
     * The stream URL of a station: the one of a list of the last minutes, else asked of the directory (byuuid). Empty
     * when the directory does not know it or cannot be reached.
     */
    public Optional<String> streamUrl(String uuid) {
        KnownUrl known = streamUrls.get(uuid);
        if (known != null && known.until() > clock.millis()) return Optional.of(known.url());
        List<Station> found = stations("/json/stations/byuuid", Map.of("uuids", uuid));
        return found.stream().filter(s -> s.uuid().equals(uuid)).map(Station::url).findFirst();
    }

    /** Counts a click of the station, as the operator asks for each start of playback (API: /json/url/{uuid}) */
    public void countClick(String uuid) {
        Thread.ofVirtual().name("radiobrowser-click").start(() -> {
            try {
                get("/json/url/" + segment(uuid), Map.of(), false);
            } catch (RuntimeException e) {
                LOGGER.debug("Radio Browser click of {} not counted: {}", uuid, e.getMessage());
            }
        });
    }

    private static Map<String, String> byClicks(int limit, boolean hideBroken) {
        return Map.of("order", "clickcount", "reverse", "true", "limit", String.valueOf(limit),
                "hidebroken", String.valueOf(hideBroken));
    }

    private List<Station> stations(String path, Map<String, String> params) {
        long now = clock.millis();
        streamUrls.values().removeIf(known -> known.until() <= now);
        List<Station> stations = new ArrayList<>();
        for (JsonNode node : get(path, params, true)) {
            String uuid = node.path("stationuuid").asString("");
            String resolved = node.path("url_resolved").asString("");
            String url = !resolved.isBlank() ? resolved : node.path("url").asString("");
            if (uuid.isBlank() || url.isBlank()) continue;
            Station station = new Station(uuid, node.path("name").asString("").strip(), url,
                    node.path("favicon").asString(""), node.path("countrycode").asString(""),
                    node.path("codec").asString(""), node.path("bitrate").asInt(0), node.path("hls").asInt(0) == 1,
                    node.path("tags").asString(""), node.path("language").asString(""),
                    node.path("homepage").asString(""));
            streamUrls.put(uuid, new KnownUrl(now + KEEP.toMillis(), url));
            stations.add(station);
        }
        return stations;
    }

    private List<Facet> facets(String path, String codeKey, boolean hideBroken, int limit) {
        List<Facet> facets = new ArrayList<>();
        for (JsonNode node : get(path, Map.of("order", "stationcount", "reverse", "true",
                "hidebroken", String.valueOf(hideBroken), "limit", String.valueOf(limit)), true)) {
            String name = node.path("name").asString("").strip();
            if (name.isEmpty()) continue;
            String code = codeKey != null ? node.path(codeKey).asString(name) : name;
            facets.add(new Facet(name, code, node.path("stationcount").asInt(0)));
        }
        return facets;
    }

    // =================================================================================================================
    // the servers
    // =================================================================================================================

    /** the answer of the first server that answers, within {@link #LIMIT}; kept for a while if keep */
    JsonNode get(String path, Map<String, String> params, boolean keep) {
        String query = params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        String key = path + (query.isEmpty() ? "" : "?" + query);
        if (keep) {
            Kept known = kept.get(key);
            if (known != null && known.until() > clock.millis()) return known.value();
        }

        RuntimeException last = null;
        long giveUp = clock.millis() + LIMIT.toMillis();
        for (URI server : servers()) {
            if (last != null && clock.millis() >= giveUp) {
                LOGGER.info("Radio Browser: no server answered {} within {} s", path, LIMIT.toSeconds());
                break;
            }
            try {
                HttpRequest request = HttpRequest.newBuilder(server.resolve(key))
                        .timeout(TIMEOUT)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .GET()
                        .build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
                JsonNode value = mapper.readTree(response.body());
                if (keep) kept.put(key, new Kept(clock.millis() + KEEP.toMillis(), value));
                return value;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            } catch (Exception e) {
                LOGGER.info("Radio Browser server {} failed for {}: {}", server.getHost(), path, e.toString());
                last = e instanceof RuntimeException r ? r : new IllegalStateException(e.toString(), e);
            }
        }
        throw last != null ? last : new IllegalStateException("no Radio Browser server");
    }

    private List<URI> servers() {
        if (servers.isEmpty() || clock.millis() > serversUntil) {
            List<URI> found = new ArrayList<>(discovery.find());
            Collections.shuffle(found);
            servers = List.copyOf(found);
            serversUntil = clock.millis() + SERVERS_KEEP.toMillis();
        }
        return servers;
    }

    private static String segment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
