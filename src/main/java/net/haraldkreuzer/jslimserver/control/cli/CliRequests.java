package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.server.ServerLifecycle;
import net.haraldkreuzer.jslimserver.control.cometd.StatusPushes;
import net.haraldkreuzer.jslimserver.control.dispatch.PlayerLookup;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestManager;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the CLI does with a line (Perl: Slim::Plugin::CLI::Plugin cli_process, cli_request_write and the queries of
 * the plugin): the request through the dispatch table, its answer as a line; login, exit and shutdown, and the
 * query can.
 */
@Component
public class CliRequests {

    private static final Logger LOGGER = LoggerFactory.getLogger(CliRequests.class);

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*([+-]?\\d+)");

    /** What happens with the connection after a line (Perl: the $exit of cli_process) */
    public enum After { STAY, CLOSE }

    /** The answer to a line, if any, and what happens then */
    public record Outcome(Optional<String> answer, After after) {
        static Outcome none() {
            return new Outcome(Optional.empty(), After.STAY);
        }
    }

    private final RequestManager requestManager;
    private final PlayerLookup playerLookup;
    private final Players players;
    private final ServerLifecycle serverLifecycle;
    private final StatusPushes statusPushes;

    public CliRequests(RequestManager requestManager, PlayerLookup playerLookup, Players players,
                       ServerLifecycle serverLifecycle, StatusPushes statusPushes) {
        this.requestManager = requestManager;
        this.playerLookup = playerLookup;
        this.players = players;
        this.serverLifecycle = serverLifecycle;
        this.statusPushes = statusPushes;
    }

    /** Perl: initPlugin — addDispatch */
    void register() {
        requestManager.addDispatch(List.of("can", "_p1", "_p2", "_p3", "_p4", "_p5", "?"), 0, 1, 0, this::can);
        requestManager.addDispatch(List.of("listen", "_newvalue"), 0, 0, 0, this::listenCommand);
        requestManager.addDispatch(List.of("listen", "?"), 0, 1, 0, this::listenQuery);
        requestManager.addDispatch(List.of("subscribe", "_functions"), 0, 0, 0, this::subscribeCommand);
    }

    /**
     * Perl: cli_process — one line.
     * TODO Perl: a line starting with "[" goes to Slim::Web::Cometd::cliHandler (not ported)
     * TODO Perl: $client->lastActivityTime for the player of the line (Java has no activity time of the player)
     */
    Outcome process(String line, CliConnection connection) {
        // Perl: string_to_array
        List<String> terms = new ArrayList<>(CliLine.terms(line));
        if (terms.isEmpty()) return Outcome.none();

        Player player = playerLookup.find(terms.getFirst());
        String clientId = null;
        if (player != null) {
            terms.removeFirst();
            clientId = player.id().value();
        } else if (terms.size() > 1 && "menu".equals(terms.get(1))) {
            // Perl: special case, allow menu requests with a disconnected client
            clientId = terms.removeFirst();
        }

        Request request = requestManager.newRequest(clientId, terms);
        String cmd = !request.getTerms().isEmpty() ? request.getTerms().getFirst()
                : !terms.isEmpty() ? terms.getFirst() : "";

        // Perl: give the command a client if it misses one (clientRandom)
        if (request.getStatus() == RequestStatus.MISSING_CLIENT) {
            Optional<Player> any = players.all().stream().filter(Player::connected).findFirst();
            if (any.isPresent()) {
                LOGGER.info("Request [{}] requires client, allocated {}", cmd, any.get().id());
                request = requestManager.newRequest(any.get().id().value(), terms);
            } else {
                LOGGER.warn("Request [{}] requires client, none found!", cmd);
            }
        }
        request.fixEncoding();
        request.setSource("CLI");
        request.setConnection(connection);

        After after = After.STAY;
        switch (cmd) {
            // Perl: cli_cmd_login — without authorize every connection is logged in
            case "login" -> request.addParam("_p2", "******");
            case "exit" -> after = After.CLOSE;
            case "shutdown" -> {
                // Perl: delay execution so we have time to reply...
                CompletableFuture.delayedExecutor(200, TimeUnit.MILLISECONDS).execute(serverLifecycle::shutdown);
                after = After.CLOSE;
            }
            default -> {
                if (request.getStatus() == RequestStatus.DISPATCHABLE) {
                    requestManager.execute(request);
                    if (request.isStatusError()) {
                        LOGGER.error("Request [{}] failed with error: {}", cmd, request.getStatus());
                    } else {
                        request = done(request);
                    }
                } else {
                    LOGGER.warn("Request [{}] unknown or missing client -- will echo as is...", cmd);
                }
            }
        }
        String answer = write(request);
        subscribe(request, connection);
        return new Outcome(Optional.of(answer), after);
    }

    /**
     * Perl: registerAutoExecute in statusQuery and serverstatusQuery — status and serverstatus with subscribe: are
     * pushed to the connection again when the player or the server changes (and every N seconds for subscribe:N);
     * subscribe:- cancels. After the answer, so a push comes behind it.
     * TODO Perl: displaystatus subscribe: over the CLI
     */
    private void subscribe(Request request, CliConnection connection) {
        if (request.isStatusError() || !request.isSubscribable()) return;
        String timeout = request.getParam("subscribe");
        if (timeout == null) return;
        statusPushes.subscribe(new CliTarget(connection), request, timeout);
    }

    /** Perl: a request that is still processing answers when it is done (cli_request_write as its callback) */
    private static Request done(Request request) {
        try {
            return request.whenDone().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return request;
        } catch (ExecutionException e) {
            return request;
        }
    }

    /** Perl: cli_request_write — renderAsArray, array_to_string with the request's player */
    static String write(Request request) {
        String clientId = request.getPlayerId() != null ? request.getPlayerId().value() : null;
        return CliLine.format(clientId, request.renderAsArray());
    }

    /**
     * Perl: listenCommand — listen 1: every notification, listen 0: none, listen: switches.
     * Unlike Perl: Perl switches on only the first time (it asks whether the connection ever had a subscription);
     * Java switches like the documentation says.
     */
    private void listenCommand(Request request) {
        if (!(request.getConnection() instanceof CliConnection connection)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String param = request.getParam("_newvalue");
        int value = param == null ? (connection.listen() == null ? 1 : 0) : perlNumber(param);
        if (value == 0) connection.listen(null);
        else if (value == 1) connection.listen(new Listen.All());
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl: listenQuery — 1 if the connection listens (to everything or to some commands) */
    private void listenQuery(Request request) {
        if (!(request.getConnection() instanceof CliConnection connection)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        request.addResult("_listen", connection.listen() != null ? 1 : 0);
        request.setStatus(RequestStatus.DONE);
    }

    /**
     * Perl: subscribeCommand — subscribe cmd1,cmd2: the notifications of these commands.
     * Unlike Perl: without a list Perl cancels the subscription of no connection (cli_subscribe_terms_none without
     * the socket); Java cancels the connection's.
     */
    private void subscribeCommand(Request request) {
        if (!(request.getConnection() instanceof CliConnection connection)) {
            request.setStatus(RequestStatus.BAD_PARAMS);
            return;
        }
        String functions = request.getParam("_functions");
        connection.listen(functions != null ? new Listen.Commands(List.of(functions.split(","))) : null);
        request.setStatus(RequestStatus.DONE);
    }

    /** Perl's == on a string: the leading number, 0 for none */
    private static int perlNumber(String text) {
        Matcher m = LEADING_NUMBER.matcher(text);
        try {
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Perl: canQuery — whether the dispatch table knows the request (login, exit, shutdown always) */
    private void can(Request request) {
        List<String> array = new ArrayList<>();
        // get all parameters in the array - we stored up to 5 params
        for (int i = 1; i <= 5; i++) {
            String elem = request.getParam("_p" + i);
            if (elem == null || "?".equals(elem)) {
                // remove empty and ? entries so we don't echo these back
                request.getParams().remove("_p" + i);
            } else {
                array.add(elem);
            }
        }
        String first = array.isEmpty() ? "" : array.getFirst();
        boolean can;
        if (first.equals("login") || first.equals("shutdown") || first.equals("exit")) {
            // these do not go through the normal mechanism and are always available
            can = true;
        } else {
            can = requestManager.newRequest(null, array).getStatus() != RequestStatus.UNKNOWN_IN_DISPATCH_TABLE;
        }
        request.addResult("_can", can ? 1 : 0);
        request.setStatus(RequestStatus.DONE);
    }
}
