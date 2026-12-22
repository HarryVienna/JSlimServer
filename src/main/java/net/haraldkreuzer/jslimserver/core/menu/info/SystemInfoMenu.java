package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.library.LibraryTotals;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Folder;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Text;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The system information (server, library, players, folders) for all clients (Perl: Slim::Menu::SystemInfo; the
 * order is defined at http://wiki.slimdevices.com/index.php/UserInterfaceHierarchy).
 * <p>
 * Unlike Perl: the Perl specific items of the server (Perl version, Audio::Scan, Mozilla::CA, Net::SSLeay,
 * IO::Socket::SSL) are the Java runtime; the log files of Slim::Utils::Log are not ported (empty).
 */
@Service
public class SystemInfoMenu extends InfoMenu<Void> {

    private final LibraryTotals libraryTotals;
    private final SettingsStore settings;
    private final ServerHost serverHost;
    private final Players players;
    private final Plugins plugins;
    private final Translations translations;
    private final MenuTexts menuTexts;
    private final Path databaseDir;

    public SystemInfoMenu(LibraryTotals libraryTotals, SettingsStore settings, ServerHost serverHost, Players players,
                          Plugins plugins, @Value("${jslimserver.db-dir}") Path databaseDir, Translations translations,
                          MenuTexts menuTexts) {
        this.translations = translations;
        this.menuTexts = menuTexts;
        this.libraryTotals = libraryTotals;
        this.settings = settings;
        this.serverHost = serverHost;
        this.players = players;
        this.plugins = plugins;
        this.databaseDir = databaseDir;

        register(Provider.after("server", "top", this::server));
        register(Provider.after("library", "server", this::library));
        register(Provider.after("currentplayer", "library", this::currentPlayer));
        register(Provider.after("players", "currentplayer", this::players));
        register(Provider.after("dirs", "players", this::dirs));
        register(Provider.after("logs", "dirs", this::logs));
        register(Provider.after("plugins", "logs", this::plugins));
    }

    @Override
    protected String name() {
        return "INFORMATION";
    }

    /** "label: value" (Perl: string('…') . string('COLON') . ' ' . value) */
    private static Text line(String token, Object value) {
        return line(MenuText.token(token), value);
    }

    private static Text line(MenuText.Token label, Object value) {
        return new Text(MenuText.labelled(label, value));
    }

    /** a label that has a short form on small screens (Perl: string('…' . $abbr) with $abbr = '_ABBR' in menu mode) */
    private static MenuText.Token shortOnSmallScreens(String token) {
        return MenuText.token(token).shortened(MenuText.Short.SMALL_SCREENS);
    }

    /** Perl: infoServer($client, $tags) */
    private List<DisplayEntry> server(MenuContext context, Void none) {
        List<DisplayEntry> items = new ArrayList<>();

        items.add(new Text(MenuText.join(MenuText.token("SQUEEZEBOX_SERVER"), MenuText.text(" "),
                MenuText.token("INFORMATION_VERSION"), MenuText.token("COLON"),
                MenuText.text(String.format(" %s - %s @ %s", serverHost.version(), serverHost.revision(),
                        serverHost.buildDate())))));

        items.add(line("INFORMATION_HOSTNAME", serverHost.hostName()));
        items.add(line(shortOnSmallScreens("INFORMATION_SERVER_IP"), serverHost.address()));
        items.add(line(shortOnSmallScreens("INFORMATION_SERVER_HTTP"), serverHost.httpPort()));

        // Perl: Slim::Utils::Unicode::currentLocale()
        items.add(new Text(MenuText.join(shortOnSmallScreens("INFORMATION_OPERATINGSYSTEM"), MenuText.token("COLON"),
                MenuText.text(String.format(" %s - %s - %s ", System.getProperty("os.name"),
                        settings.get(ServerSettings.AREA).text().language(), Charset.defaultCharset().name())))));

        String arch = System.getProperty("os.arch");
        items.add(line(shortOnSmallScreens("INFORMATION_ARCHITECTURE"), arch != null ? arch : "unknown"));

        // Unlike Perl: the Java runtime instead of PERL_VERSION, Audio::Scan, Mozilla::CA, Net::SSLeay, IO::Socket::SSL
        items.add(new Text(MenuText.join(MenuText.text("Java"), MenuText.token("COLON"),
                MenuText.text(" " + System.getProperty("java.version") + " - " + System.getProperty("java.vm.name")))));

        // TODO Perl: DATABASE_VERSION — $sqlHelperClass->sqlVersionLong(Slim::Schema->dbh)

        items.add(line("INFORMATION_CLIENTS", players.all().size()));

        return List.of(new Folder(MenuText.token("INFORMATION_MENU_SERVER"), items));
    }

    /** Perl: infoLibrary($client) */
    private List<DisplayEntry> library(MenuContext context, Void none) {
        // TODO Perl: Slim::Schema::hasLibrary() (NO_LIBRARY) and Slim::Music::Import->stillScanning (RESCANNING_SHORT)
        LibraryTotals.Totals totals = libraryTotals.totals();

        return List.of(new Folder(MenuText.token("INFORMATION_MENU_LIBRARY"), List.of(
                line("INFORMATION_TRACKS", translations.delimitThousands(totals.tracks())),
                line("INFORMATION_ALBUMS", translations.delimitThousands(totals.albums())),
                line("INFORMATION_ARTISTS", translations.delimitThousands(totals.artists())),
                line("INFORMATION_GENRES", translations.delimitThousands(totals.genres())),
                line("INFORMATION_TIME", timeFormat(libraryTotals.totalTime())))));
    }

    /** Perl: Slim::Utils::DateTime::timeFormat($time) — h:mm:ss */
    private static String timeFormat(double time) {
        long t = (long) time;
        return String.format("%d:%02d:%02d", t / 3600, (t / 60) % 60, t % 60);
    }

    /** Perl: infoCurrentPlayer($client, $tags) */
    private List<DisplayEntry> currentPlayer(MenuContext context, Void none) {
        if (context.player() == null) return List.of();
        Player player = context.player();
        return List.of(new Folder(MenuText.token("INFORMATION_SPECIFIC_PLAYER", name(player)), playerInfo(player)));
    }

    private String name(Player player) {
        return settings.get(PlayerSettings.AREA, player.id()).name();
    }

    /** Perl: infoPlayers($client, $tags) */
    private List<DisplayEntry> players(MenuContext context, Void none) {
        List<Player> known = new ArrayList<>(players.all());
        if (known.isEmpty()) return List.of();

        known.sort(Comparator.comparing(this::name));

        List<DisplayEntry> items = new ArrayList<>();
        for (Player player : known) {
            items.add(new Folder(MenuText.text(name(player)), playerInfo(player)));
        }
        return List.of(new Folder(MenuText.token("INFORMATION_MENU_PLAYER"), items));
    }

    /** Perl: _getPlayerInfo($client, $tags) — the details of a player, short labels where there are any */
    private static List<DisplayEntry> playerInfo(Player player) {
        Integer signal = player.signalStrength().orElse(null);

        Object[][] info = {
                // {"INFORMATION_PLAYER_NAME_ABBR", name},
                {"INFORMATION_PLAYER_MODEL", player.profile().modelName()},
                {"PLAYER_TYPE", player.profile().model()},
                {"INFORMATION_FIRMWARE_ABBR", player.revision()},
                // Perl: $client->ip — (split(':', $client->ipport))[0], the last address also while disconnected
                {"INFORMATION_PLAYER_IP", player.remoteAddress().map(a -> a.getAddress().getHostAddress()).orElse("")},
                // {"INFORMATION_PLAYER_PORT", ...},
                // Perl: $client->macaddress — lower case like the player id
                {"INFORMATION_PLAYER_MAC", player.id().value()},
                {"INFORMATION_PLAYER_SIGNAL_STRENGTH", signal != null && signal != 0 ? signal + "%" : null},
                // TODO Perl: $client->voltage (Boom)
                {"INFORMATION_PLAYER_VOLTAGE", null},
        };

        List<DisplayEntry> details = new ArrayList<>();
        for (Object[] entry : info) {
            if (entry[1] == null) continue;
            details.add(line(MenuText.token((String) entry[0]).shortened(MenuText.Short.ALWAYS), entry[1]));
        }

        return details;
    }

    /** Perl: infoDirs($client) */
    private List<DisplayEntry> dirs(MenuContext context, Void none) {
        return List.of(new Folder(MenuText.token("FOLDERS"), List.of(
                line("INFORMATION_CACHEDIR", databaseDir.toAbsolutePath().normalize()),
                // Perl: Slim::Utils::Prefs::dir()
                line("INFORMATION_PREFSDIR", settings.directory()),
                // don't display SC's own plugin folder - the user shouldn't care about it
                // TODO Perl: Slim::Utils::OSDetect::dirsFor('Plugins'), Slim::Utils::Misc::getBinPaths()
                line("INFORMATION_PLUGINDIRS", ""),
                line("INFORMATION_BINDIRS", ""))));
    }

    /** Perl: infoLogs($client) — TODO Perl: Slim::Utils::Log->getLogFiles() (the log files of the server) */
    private List<DisplayEntry> logs(MenuContext context, Void none) {
        return List.of(new Folder(MenuText.token("SETUP_DEBUG_SERVER_LOG"), List.of()));
    }

    /**
     * Perl: infoPlugins($client, $tags) — all plugins, on or off (allPlugins), as "name - vVERSION", sorted by that
     * text
     */
    private List<DisplayEntry> plugins(MenuContext context, Void none) {
        if (context.player() == null) return List.of();
        List<DisplayEntry> items = plugins.all().stream()
                .map(plugin -> MenuText.join(MenuText.token(plugin.nameToken()), MenuText.text(" - v" + plugin.version())))
                .sorted(Comparator.comparing(text -> menuTexts.render(text, TextForm.FULL)))
                .<DisplayEntry>map(Text::new)
                .toList();
        return List.of(new Folder(MenuText.token("INFORMATION_MENU_MODULE"), items));
    }
}
