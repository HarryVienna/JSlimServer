package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The dispatch table and the execution of requests (Perl: Slim::Control::Request — addDispatch, new, execute).
 * Notifications without a request are RequestNotifier's, player commands of control go through RequestCommands.
 *
 * Perl: $dispatchDB is a tree of verbs; each leaf ('::') holds two entries,
 * [0] for the command form and [1] for the query form ending in '?'.
 */
@Service
public class RequestManager implements CommandRegistry, SmartInitializingSingleton {

    private static final Logger LOGGER = LoggerFactory.getLogger(RequestManager.class);

    /** Perl: $requestLineRef->[$i] =~ /([^:]+):(.*)/ */
    private static final Pattern TAG_PATTERN = Pattern.compile("([^:]+):(.*)", Pattern.DOTALL);

    private final ApplicationEventPublisher eventPublisher;
    private final PlayerLookup playerLookup;
    private final PlayerMailboxes mailboxes;
    private final Translations translations;
    private final ObjectProvider<CommandRegistrar> registrars;

    /** Perl: $dispatchDB */
    private final DispatchNode dispatchDB = new DispatchNode();

    private static class DispatchNode {
        final Map<String, DispatchNode> children = new HashMap<>();
        /** Perl: '::' leaf — [0] = command, [1] = query ending in '?'. null if verbs are only a prefix. */
        DispatchEntry[] leaf;
    }

    @Autowired
    public RequestManager(ApplicationEventPublisher eventPublisher, PlayerLookup playerLookup,
                          PlayerMailboxes mailboxes, Translations translations,
                          ObjectProvider<CommandRegistrar> registrars) {
        this.eventPublisher = eventPublisher;
        this.playerLookup = playerLookup;
        this.mailboxes = mailboxes;
        this.translations = translations;
        this.registrars = registrars;
    }

    /**
     * Perl: Request.pm init() — lets every {@link CommandRegistrar} add its verbs to the dispatch tree once all
     * singleton beans are created, before the HTTP/CLI servers accept requests.
     */
    @Override
    public void afterSingletonsInstantiated() {
        // Perl: Jive.pm — menustatus is only a notification target: [0, 0, 0, sub { warn "menustatus query" }]
        addDispatch(List.of("menustatus", "_data", "_action"), 0, 0, 0, r -> LOGGER.warn("menustatus query"));
        // Perl: a command that does nothing — the cancel of the confirmations
        addDispatch(List.of("jiveblankcommand"), 0, 0, 0, r -> r.setStatus(RequestStatus.DONE));

        registrars.orderedStream().forEach(registrar -> registrar.register(this));
    }

    /**
     * Perl: Request.pm addDispatch($arrayCmdRef, $arrayDataRef).
     * Splits the terms into verbs and parameter names (starting with '_' or equal to '?')
     * and stores the entry in the verb tree.
     *
     * @return the previously registered function, if any (Perl: $prevFunc)
     */
    @Override
    public Consumer<Request> addDispatch(List<String> terms, int needsClient, int isQuery, int hasTags,
                                         boolean subscribable, Consumer<Request> function) {
        List<String> request = new ArrayList<>();
        List<String> params  = new ArrayList<>();

        // Perl: split CmdRef into request verbs and param tokens
        for (String entry : terms) {
            boolean isParam = entry.startsWith("_") || "?".equals(entry);
            if (params.isEmpty()) {
                if (isParam) params.add(entry); else request.add(entry);
            } else {
                if (!isParam) {
                    LOGGER.warn("param {} invalid - must start with _ or be ?", entry);
                    return null;
                }
                params.add(entry);
            }
        }

        // Perl: is this a query
        int query = 0;
        if ("?".equals(terms.get(terms.size() - 1))) {
            if (isQuery != 0) query = 1;
            else LOGGER.warn("bady formed query - last param is ? but query flag not set");
        }

        DispatchNode node = dispatchDB;
        for (String verb : request) {
            node = node.children.computeIfAbsent(verb, k -> new DispatchNode());
        }
        if (node.leaf == null) node.leaf = new DispatchEntry[2];

        Consumer<Request> prevFunc = node.leaf[query] != null ? node.leaf[query].getFunction() : null;
        LOGGER.info("Adding dispatch: [{}]", String.join(" ", terms));
        node.leaf[query] = new DispatchEntry(params, needsClient, isQuery, hasTags, subscribable, function);
        return prevFunc;
    }

    // =========================================================================
    // Request creation — Perl: Request->new($clientid, $requestLineRef)
    // =========================================================================

    /**
     * Perl: Slim::Control::Request->new($clientid, $requestLineRef).
     *
     * Walks the dispatch tree along the request verbs, names the positional parameters
     * from the addDispatch terms, parses remaining "tag:value" args if hasTags,
     * and stores everything else as "_p$i".
     *
     * @param clientId    player id (MAC) or null
     * @param requestLine the command array, e.g. ["status", "-", 1, "tags:aAl"]
     */
    public Request newRequest(String clientId, List<?> rawRequestLine) {
        // Perl turns a number into a string once it is used as one. Request::new does that to
        // every arg used as a hash key in the tree walk and to the last arg ("ne '?'"); the
        // mutated line is what LMS echoes back. See mapping-rules.md 11a.
        List<Object> requestLine = new ArrayList<>(rawRequestLine);
        Player player = playerLookup.find(clientId);
        List<String> verbs = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();

        int i = 0;
        DispatchNode search = dispatchDB;

        // Perl: traverse the dispatch tree looking for a match on the request verbs
        // ($search->{ $requestLineRef->[$i] } stringifies each arg it looks up)
        while (i < requestLine.size()) {
            requestLine.set(i, PerlUtils.stringify(requestLine.get(i)));
            if (!search.children.containsKey(str(requestLine.get(i)))) break;
            verbs.add(str(requestLine.get(i)));
            search = search.children.get(str(requestLine.get(i++)));
        }

        Operation operation = Operation.of(
                verbs.isEmpty() ? (requestLine.isEmpty() ? null : str(requestLine.get(0))) : verbs.get(0),
                verbs.size() > 1 ? verbs.get(1) : null,
                verbs.size() > 2 ? verbs.get(2) : null,
                false);
        Request request = new Request(player, operation, params);
        request.setRequestLine(requestLine);
        request.setTerms(List.copyOf(verbs));

        if (search.leaf != null) {
            DispatchEntry found;
            // Perl: $requestLineRef->[-1] ne '?' — string comparison, stringifies the last arg
            if (!requestLine.isEmpty()) {
                requestLine.set(requestLine.size() - 1, PerlUtils.stringify(requestLine.get(requestLine.size() - 1)));
            }
            boolean queryForm = !requestLine.isEmpty() && "?".equals(str(requestLine.get(requestLine.size() - 1)));

            if (!queryForm) {
                found = search.leaf[0];
                if (found != null) {
                    for (String param : found.getParams()) {
                        params.put(param, i < requestLine.size() ? requestLine.get(i) : null);
                        i++;
                    }
                }
            } else {
                found = search.leaf[1];
                if (found != null) {
                    for (String param : found.getParams()) {
                        if (!"?".equals(param)) params.put(param, i < requestLine.size() ? requestLine.get(i) : null);
                        i++;
                    }
                }
            }

            if (found == null) {
                request.setStatus(RequestStatus.UNKNOWN_IN_DISPATCH_TABLE);
                return request;
            }

            // Perl: extract any remaining params
            for (; i < requestLine.size(); i++) {
                Object arg = requestLine.get(i);
                if (arg instanceof Map<?, ?> map) {
                    // Unlike Perl: Perl does not merge hashes; kept because the Java Comet path did so before.
                    map.forEach((k, v) -> params.put(String.valueOf(k), v != null ? v.toString() : null));
                    continue;
                }
                Matcher m = arg instanceof String s && found.getHasTags() != 0 ? TAG_PATTERN.matcher(s) : null;
                if (m != null && m.matches()) {
                    params.put(m.group(1), m.group(2));     // tagged params
                } else {
                    params.put("_p" + i, arg);               // positional params
                }
            }

            operation.setIsQuery(found.getIsQuery() != 0);
            request.setPrimaryFunction(found.getFunction());
            request.setNeedsClient(found.getNeedsClient());
            request.setSubscribable(found.isSubscribable());

            if (found.getFunction() == null) {
                // Perl: Mark as not dispatchable as no function
                request.setStatus(RequestStatus.UNKNOWN_IN_DISPATCH_TABLE);
            } else if (found.getNeedsClient() != 0 && player == null) {
                if (found.getNeedsClient() == 2 && clientId != null) {
                    // Perl: special case where there is a clientid but there is no attached client
                    request.setDisconnectedClientId(clientId);
                    request.setStatus(RequestStatus.DISPATCHABLE);
                } else {
                    request.setStatus(RequestStatus.MISSING_CLIENT);
                }
            } else {
                request.setStatus(RequestStatus.DISPATCHABLE);
            }
        } else {
            // Perl: no match in dispatch table — copy remaining to positional params
            request.setStatus(RequestStatus.UNKNOWN_IN_DISPATCH_TABLE);
            for (; i < requestLine.size(); i++) {
                params.put("_p" + i, requestLine.get(i));
            }
            LOGGER.info("Request {}: no match in dispatchDB!", requestLine);
        }
        return request;
    }

    // =========================================================================
    // Request lifecycle — Perl: Request->execute()
    // =========================================================================

    /**
     * Perl: Request::execute() of a request made by {@link #newRequest}. A request for a player runs in that player's
     * mailbox — all commands and the queries that need a player. Queries that do not
     * (library, server) run in parallel on the caller's thread, also when a player id is given (Jive sends it with
     * every request).
     */
    public void execute(Request request) {
        Player player = request.getPlayer();
        if (player != null && runsInMailbox(request)) {
            mailboxes.of(player.id()).run(() -> executeHere(request));
        } else {
            executeHere(request);
        }
    }

    private static boolean runsInMailbox(Request request) {
        return !isQuery(request) || request.getNeedsClient() != 0;
    }

    private static boolean isQuery(Request request) {
        return request.getOperation() != null && Boolean.TRUE.equals(request.getOperation().getIsQuery());
    }

    private void executeHere(Request request) {
        if (request.isStatusError()) {
            LOGGER.warn("Request {} not dispatchable: {}", request.getOperation(), request.getStatus());
            return;
        }

        // Perl: notify for commands — push @notificationQueue, $self; the queue is processed after the
        // execution (checkNotifications), so the subscribers (the CLI connections that listen) see every command.
        boolean isCommand = !isQuery(request);

        // Perl: the language the client asked for holds for the time of the request (languageOverride, reset
        // by $finish after execute) — the notifications below are the server's again
        if (isCommand) eventPublisher.publishEvent(new CommandStarted(request));

        Runnable execution = () -> {
            try {
                request.getPrimaryFunction().accept(request);
            } catch (Exception e) {
                LOGGER.error("Error executing handler for {}: {}", request.getOperation(), e.getMessage(), e);
                request.setStatus(RequestStatus.BAD_DISPATCH);
            }
        };
        if (request.getLanguage() != null) translations.inLanguage(request.getLanguage(), execution);
        else execution.run();

        // Perl: executeDone takes the notification back unless the command is done; one still processing keeps it
        if (isCommand) {
            eventPublisher.publishEvent(request.isStatusError() ? new CommandDropped(request)
                    : new RequestEvent(this, request));
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static String str(Object o) {
        return o != null ? o.toString() : null;
    }
}
