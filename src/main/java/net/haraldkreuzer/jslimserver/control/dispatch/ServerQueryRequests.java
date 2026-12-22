package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.player.QueueView;
import net.haraldkreuzer.jslimserver.core.player.PlayerQueries;
import net.haraldkreuzer.jslimserver.core.library.LibraryTotals;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.control.settings.ServerPrefs;
import net.haraldkreuzer.jslimserver.control.settings.PlayerPrefs;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.server.ServerHost;
import net.haraldkreuzer.jslimserver.core.firmware.Firmware;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The LMS form of the server and its players (Perl: Slim::Control::Queries serverstatusQuery, playersQuery,
 * _addPlayersLoop, versionQuery, infoTotalQuery, playerXQuery, syncGroupsQuery; the totals of the library are
 * {@link LibraryTotals}). The players come from core.player ({@link Players}).
 */
@Component
public class ServerQueryRequests implements CommandRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerQueryRequests.class);

    /** Perl: firmwareUpgradeQuery — the revision of firmwareVersion, "7.7.3 r16676" */
    private static final Pattern FIRMWARE_REVISION = Pattern.compile("\\sr(\\d+)");

    private final SettingsStore settings;
    private final ServerPrefs serverPrefs;
    private final PlayerPrefs playerPrefs;
    private final ServerHost serverHost;
    private final ScanRequests scans;
    private final LibraryTotals libraryTotals;
    private final Players players;
    private final PlayerSettingsService playerSettings;
    private final PlayerLookup playerLookup;
    private final PlayerQueries playerQueries;
    private final Firmware firmware;

    public ServerQueryRequests(SettingsStore settings, ServerPrefs serverPrefs, PlayerPrefs playerPrefs,
                               ServerHost serverHost, ScanRequests scans,
                               LibraryTotals libraryTotals, Players players, PlayerSettingsService playerSettings,
                               PlayerLookup playerLookup, PlayerQueries playerQueries, Firmware firmware) {
        this.firmware = firmware;
        this.playerLookup = playerLookup;
        this.playerQueries = playerQueries;
        this.settings = settings;
        this.serverPrefs = serverPrefs;
        this.playerPrefs = playerPrefs;
        this.serverHost = serverHost;
        this.scans = scans;
        this.libraryTotals = libraryTotals;
        this.players = players;
        this.playerSettings = playerSettings;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("players", "_index", "_quantity"), 0, 1, 1, this::players);
        registry.addDispatch(List.of("serverstatus", "_index", "_quantity"), 0, 1, 1, true, this::serverstatus);
        registry.addDispatch(List.of("version", "?"), 0, 1, 0, this::version);
        for (String entity : List.of("albums", "artists", "genres", "songs", "duration"))
            registry.addDispatch(List.of("info", "total", entity, "?"), 0, 1, 0, this::infoTotal);
        registry.addDispatch(List.of("player", "count", "?"), 0, 1, 0, this::playerX);
        for (String entity : List.of("address", "displaytype", "id", "uuid", "ip", "model", "isplayer", "name", "canpoweroff"))
            registry.addDispatch(List.of("player", entity, "_IDorIndex", "?"), 0, 1, 0, this::playerX);
        registry.addDispatch(List.of("syncgroups", "?"), 0, 1, 0, this::syncgroups);
        registry.addDispatch(List.of("date"), 0, 1, 1, this::dateQuery);
        registry.addDispatch(List.of("firmwareupgrade"), 0, 1, 1, this::firmwareUpgradeQuery);
    }

    /** Perl: Slim::Player::Client::clients — every player that said HELO since the start */
    private List<Player> clients() {
        return new ArrayList<>(players.all());
    }

    /**
     * Perl: $client->revision — the HELO's revision is a number (Squeezebox), a SqueezePlay's firmware a string
     */
    private static Object firmware(String revision) {
        return revision != null && revision.matches("\\d+") ? Integer.valueOf(revision) : revision;
    }

    /** Perl: Queries.pm serverstatusQuery */
    public void serverstatus(Request request) {
        // Perl: if (Slim::Schema::hasLibrary()) — Java always has a library
        scans.serverStatus(request);

        // Perl: add version — the fake-version branch for SqueezePlay < 7.8.0 is not ported
        request.addResult("version", serverHost.version());

        // Perl: add server_uuid
        request.addResult("uuid", settings.get(ServerSettings.AREA).identity().uuid().toString());

        // Perl: Slim::Utils::OSDetect->getOS()->getMACAddress() — LMS 8.3.0 on Windows returns
        // nothing here (no "mac" in its serverstatus), so it is omitted.

        request.addResult("ip", serverHost.address());
        // Perl: $prefs->get('httpport') — prefs values are strings in Perl
        request.addResult("httpport", serverPrefs.read("httpport").orElseThrow());

        // Perl: add totals — Slim::Schema->totals($client), Slim::Schema->totalTime()
        LibraryTotals.Totals totals = libraryTotals.totals();
        request.addResult("info total albums",   totals.albums());
        request.addResult("info total artists",  totals.artists());
        request.addResult("info total genres",   totals.genres());
        request.addResult("info total songs",    totals.tracks());
        // Unlike Perl: an empty library gives 0, Perl's SUM gives no value
        request.addResult("info total duration", libraryTotals.totalTime());

        List<String> playerPrefs = null;
        String prefList = request.getParam("prefs");
        if (prefList != null) {
            for (String pref : prefList.split(",")) {
                // Perl: $prefs->get($pref) of the server's namespace — a name with a namespace is not one of them
                if (pref.contains(":")) continue;
                serverPrefs.read(pref).ifPresent(value -> request.addResult(pref, value));
            }
        }
        String playerPrefList = request.getParam("playerprefs");
        if (playerPrefList != null) {
            playerPrefs = List.of(playerPrefList.split(","));
        }

        // get our parameters
        Object index    = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");

        List<Player> clients = clients();
        int count = clients.size();
        request.addResult("player count", count);

        Request.Normalized n = request.normalize(index, quantity, count);
        if (n.valid()) {
            addPlayersLoop(request, clients, n, playerPrefs);
        }

        // Perl: if (!main::NOMYSB) — mysqueezebox.com players. Not supported, so always 0
        // (sn_players_loop is only added when the count is > 0).
        request.addResult("sn player count", 0);

        // Perl: players connected to other servers (Slim::Networking::Discovery::Players).
        // Unlike Perl: server discovery is not ported, so other_players_loop is never added.
        request.addResult("other player count", 0);

        // Perl: manage the subscription (registerAutoExecute) — here control.cometd StatusPushes, for Cometd and the CLI

        request.setStatus(RequestStatus.DONE);
    }

    /** ['version', '?'] — Perl: versionQuery */
    public void version(Request request) {
        request.addResult("_version", serverHost.version());
        request.setStatus(RequestStatus.DONE);
    }

    /** ['info', 'total', 'albums'|'artists'|'genres'|'songs'|'duration', '?'] — Perl: infoTotalQuery */
    public void infoTotal(Request request) {
        String entity = request.getRequest(2);
        if ("duration".equals(entity)) {
            request.addResult("_duration", libraryTotals.totalTime());
        } else {
            LibraryTotals.Totals totals = libraryTotals.totals();
            Object value = switch (entity) {
                case "albums" -> totals.albums();
                case "artists" -> totals.artists();
                case "genres" -> totals.genres();
                case "songs" -> totals.tracks();
                default -> null;
            };
            if (value == null) {
                request.setStatus(RequestStatus.BAD_DISPATCH);
                return;
            }
            request.addResult("_" + entity, value);
        }
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['player', 'count'|'name'|'address'|'ip'|'id'|'model'|'displaytype'|'isplayer'|'canpoweroff'|'uuid', …, '?'] —
     * Perl: playerXQuery. The player by its id, else by its index in the list of players (as in players), else by
     * anything getClient knows (name, ip). Nothing for an unknown player.
     */
    public void playerX(Request request) {
        String entity = request.getRequest(1);
        if ("count".equals(entity)) {
            request.addResult("_count", clients().size());
            request.setStatus(RequestStatus.DONE);
            return;
        }
        String param = request.getParam("_IDorIndex");
        Player client = null;
        if (param != null && PlayerId.isValid(param)) {
            client = players.of(PlayerId.of(param)).orElse(null);
        } else if (param != null) {
            // Perl: $clients[$clientparam] — a term that is no number is index 0, a negative one counts from the end
            List<Player> all = clients();
            int index = (int) PerlUtils.toNumber(param);
            if (index < 0) index += all.size();
            if (index >= 0 && index < all.size()) client = all.get(index);
        }
        // brute force attempt using eg. player's IP address (web clients)
        if (client == null && param != null) client = playerLookup.find(param);

        if (client != null) {
            String key = "_" + entity;
            switch (entity) {
                case "name" -> request.addResult(key, playerSettings.get(PlayerSettings.AREA, client.id()).name());
                case "address", "id" -> request.addResult(key, client.id().value());
                case "ip" -> request.addResult(key, client.remoteAddress()
                        .map(a -> a.getAddress().getHostAddress() + ":" + a.getPort()).orElse(null));
                case "model" -> request.addResult(key, client.profile().model());
                // Perl: isPlayer and canPowerOff — every slimproto player here
                case "isplayer", "canpoweroff" -> request.addResult(key, 1);
                case "displaytype" -> request.addResult(key, Display.of(client).map(d -> d.vfdmodel()).orElse(null));
                case "uuid" -> request.addResult(key, client.uuid().orElse(null));
                default -> { }
            }
        }
        request.setStatus(RequestStatus.DONE);
    }

    /** ['syncgroups', '?'] — Perl: syncGroupsQuery; without sync there are no groups */
    public void syncgroups(Request request) {
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: Queries.pm playersQuery */
    public void players(Request request) {
        Object index    = request.getParams().get("_index");
        Object quantity = request.getParams().get("_quantity");

        List<String> prefs = new ArrayList<>();
        String prefList = request.getParam("playerprefs");
        if (prefList != null) {
            prefs = List.of(prefList.split(","));
        }

        List<Player> clients = clients();
        int count = clients.size();

        Request.Normalized n = request.normalize(index, quantity, count);
        request.addResult("count", count);

        if (n.valid()) {
            addPlayersLoop(request, clients, n, prefs);
        }

        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: Queries.pm _addPlayersLoop($request, $start, $end, $savePrefs) — of the players the count was taken of (a
     * player that comes or goes meanwhile would make them differ)
     */
    private void addPlayersLoop(Request request, List<Player> players, Request.Normalized range,
                                List<String> savePrefs) {
        // Perl: my $idx = $start; — the first playerindex is the raw _index scalar ("0"),
        // later ones are numbers after $idx++.
        Object idx = range.start();
        int cnt = 0;
        if (players.isEmpty()) return;

        String loop = "players_loop";
        for (Player eachclient : players.subList(range.startIndex(), range.end() + 1)) {
            PlayerSettings settings = playerSettings.get(PlayerSettings.AREA, eachclient.id());
            request.addResultLoop(loop, cnt, "playerindex", idx);
            request.addResultLoop(loop, cnt, "playerid", eachclient.id().value());
            request.addResultLoop(loop, cnt, "uuid", eachclient.uuid().orElse(null));
            request.addResultLoop(loop, cnt, "ip", eachclient.remoteAddress()
                    .map(address -> address.getAddress().getHostAddress() + ":" + address.getPort()).orElse(""));
            request.addResultLoop(loop, cnt, "name", settings.name());
            if (eachclient.sequenceNumber().isPresent()) {
                // Perl keeps seq_no as the string received in the mixer command
                request.addResultLoop(loop, cnt, "seq_no", String.valueOf(eachclient.sequenceNumber().get()));
            }
            // Perl: $client->model(1) — the exact model, here only (player model ? has the class's model)
            request.addResultLoop(loop, cnt, "model", eachclient.profile().exactModel());
            request.addResultLoop(loop, cnt, "modelname", eachclient.profile().modelName());
            request.addResultLoop(loop, cnt, "power", settings.power().on() ? 1 : 0);
            request.addResultLoop(loop, cnt, "isplaying",
                    playerQueries.queue(eachclient.id()).map(QueueView::playing).orElse(false) ? 1 : 0);
            // Perl: 'displaytype' => $eachclient->vfdmodel() unless model eq 'http'
            int index = cnt;
            Display.of(eachclient).ifPresent(display ->
                    request.addResultLoop(loop, index, "displaytype", display.vfdmodel()));
            // Perl: isPlayer and canPowerOff — every slimproto player here
            request.addResultLoop(loop, cnt, "isplayer", 1);
            request.addResultLoop(loop, cnt, "canpoweroff", 1);
            request.addResultLoop(loop, cnt, "connected", eachclient.connected() ? 1 : 0);
            request.addResultLoop(loop, cnt, "firmware", firmware(eachclient.revision()));
            if (eachclient.needsUpgrade()) request.addResultLoop(loop, cnt, "player_needs_upgrade", 1);
            if (eachclient.upgrading()) request.addResultLoop(loop, cnt, "player_is_upgrading", 1);

            if (savePrefs != null) {
                for (String pref : savePrefs) {
                    Optional<Object> value = playerPrefs.read(eachclient.id(), pref);
                    if (value.isPresent()) request.addResultLoop(loop, cnt, pref, PerlUtils.stringify(value.get()));
                }
            }

            idx = (int) PerlUtils.toNumber(idx) + 1;
            cnt++;
        }
    }

    /**
     * ['date'] set:… — Perl: Jive.pm dateQuery: the time of the server for SqueezePlay (epoch from 7.5 on), and the
     * all-zeros field older ones expect.
     * TODO Perl: set: notifies the listeners ($request->notify(), dateQuery_filter) — date subscriptions are pushed
     * by CometdHandler
     */
    public void dateQuery(Request request) {
        long newTime = (long) PerlUtils.toNumber(request.getParam("set"));
        request.addResult("date_epoch", newTime != 0 ? newTime : System.currentTimeMillis() / 1000);
        request.addResult("date", "0000-00-00T00:00:00+00:00");
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * ['firmwareupgrade'] firmwareVersion:… machine:… — Perl: Jive.pm firmwareUpgradeQuery: the URL of the firmware in
     * the firmware folder (core.firmware), relative for a firmware from r1659 on (Bug 6828), and whether the player
     * must take it. The subscription: CometdHandler pushes the first answer; TODO Perl: firmwareUpgradeQuery_filter on
     * fwdownloaded — Java downloads nothing, a file copied into the folder counts at the player's next question.
     */
    public void firmwareUpgradeQuery(Request request) {
        String firmwareVersion = request.getParam("firmwareVersion");
        String model = PerlUtils.isTrue(request.getParam("machine")) ? request.getParam("machine") : "jive";

        // always send the upgrade url this is also used if the user opts to upgrade
        firmware.squeezePlay(model).ifPresent(fw -> {
            Matcher rev = FIRMWARE_REVISION.matcher(firmwareVersion != null ? firmwareVersion : "");
            if (rev.find() && Long.parseLong(rev.group(1)) >= 1659) {
                request.addResult("relativeFirmwareUrl", fw.path());
            } else {
                request.addResult("firmwareUrl", serverHost.url("http", fw.path()));
            }
        });

        // if this is true a firmware upgrade is forced
        request.addResult("firmwareUpgrade", firmware.squeezePlayNeedsUpgrade(firmwareVersion, model) ? 1 : 0);

        LOGGER.debug("firmwareupgrade: version={} machine={}", firmwareVersion, model);
        request.setStatus(RequestStatus.DONE);
    }
}
