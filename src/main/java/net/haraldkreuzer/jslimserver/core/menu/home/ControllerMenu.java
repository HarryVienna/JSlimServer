package net.haraldkreuzer.jslimserver.core.menu.home;

import net.haraldkreuzer.jslimserver.core.menu.MenuFeeds;
import net.haraldkreuzer.jslimserver.core.menu.MenuFeed;
import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.menu.library.MyMusic;
import net.haraldkreuzer.jslimserver.core.menu.search.RecentSearches;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static net.haraldkreuzer.jslimserver.core.menu.PlayerSetting.*;

/**
 * The home menu of a controller (SqueezePlay, Squeezebox Radio, Touch, Controller) for a player (Perl:
 * Slim::Control::Jive mainMenu): My Music, the favorites, the power switch, the settings of the player in their places
 * (settings, audio, advanced, the player's display), the album sort, the nodes of My Music, the recent searches, the
 * search. The entries come in Perl's order; where each one stands is decided here, how a controller spells it (ids,
 * weights, actions) by the presentation.
 * <p>
 * The menus of the plugins stand where each plugin says (its node and weight, like a Jive item of the LMS).
 */
@Component
public class ControllerMenu {

    /** Where an entry stands in the menu (Perl: the node of the item) */
    public enum Place { HOME, SETTINGS, AUDIO, ADVANCED, PLAYER_DISPLAY }

    /** A dialog the menu opens for the player (Perl: the go action of a settings item) */
    public enum Dialog { ALARM, SLEEP, INFORMATION, BRIGHTNESS, ALBUM_SORT, RESCAN }

    /** An entry of the controller's home menu */
    public sealed interface Entry {
        /** the node My Music on the home menu */
        record MyMusicNode() implements Entry {}

        /** the favorites (Perl: the item favorites) */
        record Favorites() implements Entry {}

        /** turns the player off or on (Perl: playerPower) */
        record Power(String playerName, boolean on) implements Entry {}

        /** the node of the audio settings */
        record AudioSettings() implements Entry {}

        /** the node of the settings of the player's display */
        record DisplaySettings() implements Entry {}

        /** a setting of the player in its place */
        record Setting(PlayerSetting setting, Place place) implements Entry {}

        /** the name of the player, changed by typing it (Perl: settingsPlayerNameChange) */
        record PlayerName(String name) implements Entry {}

        /** a dialog in its place */
        record Opens(Dialog dialog, Place place) implements Entry {}

        /** the nodes of My Music (Perl: myMusicMenu) */
        record LibraryNodes(List<MyMusic.Node> nodes) implements Entry {}

        /** the recent searches, on the home menu and under the search of My Music (Perl: recentSearchMenu) */
        record RecentSearches() implements Entry {}

        /** the global search (Perl: globalSearchMenu) */
        record GlobalSearch() implements Entry {}

        /** the digital inputs on the home menu (Perl: DigitalInput::Plugin::digitalInputItem) */
        record DigitalInput() implements Entry {}

        /** the line in on the home menu, while a cable is in it (Perl: LineIn::Plugin::lineInItem) */
        record LineIn() implements Entry {}

        /** the level of the line in, a slider (Perl: settingsLineInLevel) */
        record LineInLevel() implements Entry {}

        /** the line in always on or not (Perl: settingsLineInAlwaysOn) */
        record LineInAlwaysOn(boolean on) implements Entry {}
        /** Random Mix: its node under My Music with the mixes and the genres (Perl: RandomPlay registerPluginMenu) */
        record RandomMix() implements Entry {}

        /** the menu of a plugin in the node it chose (Perl: registerPluginMenu of OPMLBased) */
        record PluginMenu(MenuFeed feed) implements Entry {}

        /** the choice of a plugin's setting for the player, in Advanced Settings (Perl: a plugin's jiveSettings) */
        record PluginSetting(MenuFeed feed) implements Entry {}
    }

    private final PlayerSettingsMenu settingsMenu;
    private final PlayerSettingsService settings;
    private final MyMusic myMusic;
    private final RecentSearches recentSearches;
    private final MenuFeeds menuFeeds;

    public ControllerMenu(PlayerSettingsMenu settingsMenu, PlayerSettingsService settings, MyMusic myMusic,
                          RecentSearches recentSearches, MenuFeeds menuFeeds) {
        this.menuFeeds = menuFeeds;
        this.settingsMenu = settingsMenu;
        this.settings = settings;
        this.myMusic = myMusic;
        this.recentSearches = recentSearches;
    }

    /** Perl: mainMenu — the entries in Perl's order; the home menu is always a player's */
    public List<Entry> entries(MenuContext context) {
        Player player = Objects.requireNonNull(context.player(), "the home menu of no player");
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry.MyMusicNode());
        entries.add(new Entry.Favorites());
        // Perl: @pluginMenus — the menus of the plugins, each in its node
        menuFeeds.in(MenuFeed.Node.HOME).forEach(feed -> entries.add(new Entry.PluginMenu(feed)));
        // Perl: RandomPlay and Rescan registerPluginMenu — the plugins' entries come after the favorites
        entries.add(new Entry.RandomMix());
        entries.add(new Entry.Opens(Dialog.RESCAN, Place.ADVANCED));
        entries.add(power(player));
        entries.addAll(settings(player));
        // Perl: digitalInputItem — for a player with digital inputs
        if (DigitalInput.has(player)) {
            entries.add(new Entry.DigitalInput());
        }
        entries.addAll(lineIn(player));
        // Perl: AudioScrobbler::Plugin::jiveSettings — the settings of the plugins, after the line in. Unlike Perl,
        // only where the plugin has options for the player, as on the display (Perl: the condition of its setMode)
        settingsMenu.pluginSettings(context).forEach(setting -> entries.add(new Entry.PluginSetting(setting.feed())));
        entries.add(new Entry.Opens(Dialog.ALBUM_SORT, Place.ADVANCED));
        entries.add(new Entry.LibraryNodes(myMusic.nodes(context)));
        entries.addAll(recentSearchEntries());
        entries.add(new Entry.GlobalSearch());
        return entries;
    }

    /**
     * Perl: LineIn::Plugin::lineInItem($client, 0) — for a player with a line in its two settings, before them the
     * line in itself while a cable is in it
     */
    public List<Entry> lineIn(Player player) {
        if (!LineIn.has(player)) return List.of();
        List<Entry> entries = new ArrayList<>();
        if (player.lineInConnected()) entries.add(new Entry.LineIn());
        entries.add(new Entry.LineInLevel());
        entries.add(new Entry.LineInAlwaysOn(playerSettings(player).hardware().lineInAlwaysOn()));
        return entries;
    }

    /** Perl: playerPower — off while on, on while off (every player here can be turned off: canPowerOff) */
    public Entry.Power power(Player player) {
        return new Entry.Power(playerSettings(player).name(), playerSettings(player).power().on());
    }

    /**
     * Perl: playerSettingsMenu — the audio node, repeat, shuffle, alarm, the tone and output settings the player has,
     * sleep, information, the name, crossfade, volume adjustment; with a display its node with the brightness, with a
     * graphic display the text sizes
     */
    public List<Entry> settings(Player player) {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry.AudioSettings());
        entries.add(new Entry.Setting(REPEAT, Place.SETTINGS));
        entries.add(new Entry.Setting(SHUFFLE, Place.SETTINGS));
        // Perl: add alarm only if this is a slimproto player — every player here is one
        entries.add(new Entry.Opens(Dialog.ALARM, Place.SETTINGS));
        for (PlayerSetting setting : List.of(BASS, FIXED_VOLUME, TREBLE, STEREO_XL, ANALOG_OUT)) {
            if (settingsMenu.has(player, setting)) entries.add(new Entry.Setting(setting, Place.AUDIO));
        }
        entries.add(new Entry.Opens(Dialog.SLEEP, Place.SETTINGS));
        // Perl: syncMenuItem — not here: synchronizing players is not in scope (I2)
        entries.add(new Entry.Opens(Dialog.INFORMATION, Place.ADVANCED));
        entries.add(new Entry.PlayerName(playerSettings(player).name()));
        for (PlayerSetting setting : List.of(TRANSITION, REPLAY_GAIN)) {
            if (settingsMenu.has(player, setting)) entries.add(new Entry.Setting(setting, Place.AUDIO));
        }
        if (player.profile().display() != DeviceProfile.Display.NONE) {
            entries.add(new Entry.DisplaySettings());
            entries.add(new Entry.Opens(Dialog.BRIGHTNESS, Place.PLAYER_DISPLAY));
        }
        if (settingsMenu.has(player, TEXT_SIZE)) {
            entries.add(new Entry.Setting(TEXT_SIZE, Place.PLAYER_DISPLAY));
            entries.add(new Entry.Setting(TEXT_SIZE_OFF, Place.PLAYER_DISPLAY));
        }
        return entries;
    }

    /**
     * Perl: recentSearchMenu — the entries of the recent searches; in the whole menu only while there is exactly one
     * search (Perl sends them once, when the first search is remembered)
     */
    public List<Entry> recentSearchEntries() {
        return recentSearches.all().size() == 1 ? List.of(new Entry.RecentSearches()) : List.of();
    }

    private PlayerSettings playerSettings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }
}
