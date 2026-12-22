package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.With;
import net.haraldkreuzer.jslimserver.core.settings.Help;
import net.haraldkreuzer.jslimserver.core.settings.Label;
import net.haraldkreuzer.jslimserver.core.settings.SettingsArea;

import java.util.Locale;
import java.util.Optional;

/**
 * The settings of the radio directory, stored in {@code prefs/plugins/radiobrowser.yaml}.
 *
 * @param country        the country of "My country" (ISO 3166-1 alpha-2), empty: the country of the server
 * @param hideBroken     stations that failed Radio Browser's last check are left out (API: hidebroken)
 * @param listSize       the most stations a list shows
 * @param minTagStations a genre is listed only with at least this many stations
 */
@With
public record RadioBrowserSettings(
        @Label("PLUGIN_RADIOBROWSER_COUNTRY") @Help("PLUGIN_RADIOBROWSER_COUNTRY_DESC")
        Optional<@Pattern(regexp = "[A-Za-z]{2}") String> country,
        @Label("PLUGIN_RADIOBROWSER_HIDE_BROKEN") @Help("PLUGIN_RADIOBROWSER_HIDE_BROKEN_DESC")
        boolean hideBroken,
        @Label("PLUGIN_RADIOBROWSER_LIST_SIZE") @Min(10) @Max(500)
        int listSize,
        @Label("PLUGIN_RADIOBROWSER_MIN_TAG_STATIONS") @Help("PLUGIN_RADIOBROWSER_MIN_TAG_STATIONS_DESC") @Min(1)
        int minTagStations
) {

    public static final RadioBrowserSettings DEFAULTS = new RadioBrowserSettings(Optional.empty(), true, 100, 50);

    public static final SettingsArea.Global<RadioBrowserSettings> AREA =
            new SettingsArea.Global<>("plugins/radiobrowser", RadioBrowserSettings.class, DEFAULTS);

    /** the country of "My country": the setting, else the server's (its locale); empty when neither has one */
    public Optional<String> countryOrServers() {
        Optional<String> chosen = country.filter(c -> !c.isBlank()).map(c -> c.toUpperCase(Locale.ROOT));
        if (chosen.isPresent()) return chosen;
        String server = Locale.getDefault().getCountry();
        return server.length() == 2 ? Optional.of(server.toUpperCase(Locale.ROOT)) : Optional.empty();
    }
}
