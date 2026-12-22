package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.Image;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.plugins.radiobrowser.RadioBrowserClient.Facet;
import net.haraldkreuzer.jslimserver.plugins.radiobrowser.RadioBrowserClient.Station;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The menu of the radio directory: search, popular, my country, and the stations by country, genre and language (no
 * "top rated": every list comes by popularity already, the WebUI sorts a list itself). Each list is read when it is
 * opened; a station is an audio entry {@code radiobrowser://<uuid>} with its icon. Stations with HLS are left out —
 * the players cannot play it.
 * A directory that cannot be reached shows a line that says so.
 */
@Component
@ConditionalOnPlugin(value = RadioBrowserPlugin.ID, enabledByDefault = RadioBrowserPlugin.ENABLED_BY_DEFAULT)
public class RadioBrowserMenu {

    /** the icons of the entries: those of the TuneIn plugin of the LMS (the controllers show them), named by meaning
     *  so that the WebUI can draw its own (search, popular, radiolocal, countries, genres, language) */
    private static final String ICONS = "plugins/RadioBrowser/html/images/";

    private static final Logger LOGGER = LoggerFactory.getLogger(RadioBrowserMenu.class);

    private final RadioBrowserClient client;
    private final SettingsStore settings;

    public RadioBrowserMenu(RadioBrowserClient client, SettingsStore settings) {
        this.client = client;
        this.settings = settings;
    }

    /** the top level of the menu */
    public BrowseNode.Folder menu(MenuContext context) {
        RadioBrowserSettings s = settings.get(RadioBrowserSettings.AREA);
        List<BrowseNode> items = new ArrayList<>();
        items.add(new BrowseNode.Search(MenuText.token("PLUGIN_RADIOBROWSER_SEARCH"),
                words -> read(() -> stationEntries(client.search(words, s.listSize(), s.hideBroken()))),
                icon("radiosearch")));
        items.add(lazy("PLUGIN_RADIOBROWSER_POPULAR", "popular",
                () -> stationEntries(client.topClick(s.listSize(), s.hideBroken()))));
        Optional<String> country = s.countryOrServers();
        country.ifPresent(code -> items.add(lazy("PLUGIN_RADIOBROWSER_MY_COUNTRY", "radiolocal",
                () -> stationEntries(client.byCountry(code, s.listSize(), s.hideBroken())))));
        items.add(lazy("PLUGIN_RADIOBROWSER_BY_COUNTRY", "countries", () -> client.countries(s.hideBroken()).stream()
                .map(c -> facet(c, () -> client.byCountry(c.code(), s.listSize(), s.hideBroken()))).toList()));
        items.add(lazy("PLUGIN_RADIOBROWSER_BY_GENRE", "genres", () -> client.tags(s.hideBroken()).stream()
                .filter(t -> t.stationCount() >= s.minTagStations())
                .map(t -> facet(t, () -> client.byTag(t.name(), s.listSize(), s.hideBroken()))).toList()));
        items.add(lazy("PLUGIN_RADIOBROWSER_BY_LANGUAGE", "language", () -> client.languages(s.hideBroken()).stream()
                .map(l -> facet(l, () -> client.byLanguage(l.name(), s.listSize(), s.hideBroken()))).toList()));
        return new BrowseNode.Folder(MenuText.token("PLUGIN_RADIOBROWSER_MODULE_NAME"), items);
    }

    private BrowseNode lazy(String token, String icon, Supplier<List<BrowseNode>> entries) {
        return new BrowseNode.Lazy(MenuText.token(token), () -> read(entries), icon(icon));
    }

    private static Image icon(String name) {
        return new Image.Icon(ICONS + name + ".png");
    }

    /** a country, genre or language: its stations when it is opened */
    private BrowseNode facet(Facet facet, Supplier<List<Station>> stations) {
        return new BrowseNode.Lazy(MenuText.text(facet.name()), () -> read(() -> stationEntries(stations.get())));
    }

    private static List<BrowseNode> stationEntries(List<Station> stations) {
        return stations.stream().filter(station -> !station.hls()).map(RadioBrowserMenu::station).toList();
    }

    private static BrowseNode station(Station station) {
        // a station without a logo: the radio icon of the plugin (a list of the controllers is not to have gaps)
        Image icon = station.favicon() != null && station.favicon().startsWith("http")
                ? new Image.Url(station.favicon()) : icon("radio");
        List<String> tags = Arrays.stream(station.tags().split(",")).map(String::strip).filter(t -> !t.isEmpty())
                .toList();
        // the second line: format and bitrate, country, language, the first tags — e.g. "MP3 128 kbps · AT · german · jazz"
        List<String> line = new ArrayList<>();
        String format = (station.codec().isBlank() ? "" : station.codec().toUpperCase(Locale.ROOT))
                + (station.bitrate() > 0 ? " " + station.bitrate() + " kbps" : "");
        if (!format.isBlank()) line.add(format.strip());
        if (!station.countryCode().isBlank()) line.add(station.countryCode());
        if (!station.language().isBlank()) line.add(station.language());
        if (!tags.isEmpty()) line.add(String.join(", ", tags.subList(0, Math.min(3, tags.size()))));
        List<String> description = new ArrayList<>();
        if (!station.countryCode().isBlank()) description.add(station.countryCode());
        if (!station.language().isBlank()) description.add(station.language());
        if (!format.isBlank()) description.add(format.strip());
        BrowseNode.StreamInfo info = new BrowseNode.StreamInfo(
                line.isEmpty() ? null : MenuText.text(String.join(" · ", line)),
                description.isEmpty() ? null : String.join(" · ", description),
                station.bitrate(),
                tags.isEmpty() ? null : String.join(", ", tags),
                station.homepage().startsWith("http") ? station.homepage() : null);
        return new BrowseNode.UrlEntry(MenuText.text(station.name()), RadioBrowserProtocol.url(station.uuid()), icon, info);
    }

    /** the entries, or a line that the directory cannot be reached */
    private static List<BrowseNode> read(Supplier<List<BrowseNode>> entries) {
        try {
            return entries.get();
        } catch (RuntimeException e) {
            LOGGER.warn("Radio Browser not reachable: {}", e.getMessage());
            return List.of(new BrowseNode.Text(MenuText.token("PLUGIN_RADIOBROWSER_UNREACHABLE")));
        }
    }
}
