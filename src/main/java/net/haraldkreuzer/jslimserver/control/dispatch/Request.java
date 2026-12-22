package net.haraldkreuzer.jslimserver.control.dispatch;

import lombok.Getter;
import lombok.Setter;
import net.haraldkreuzer.jslimserver.core.i18n.Language;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

@Getter
@Setter
public class Request {
    /** The player the request is for (Perl: $request->client); null for none */
    private final Player player;
    private Operation operation;
    private final Map<String, Object> params;
    private Consumer<Request> primaryFunction;
    /** set by the handler, perhaps on another thread when it answers later; read by whoever waits (whenDone) */
    private volatile RequestStatus status;

    /** Result accumulator — equivalent to Perl's $request->addResult(key, value). */
    private final Map<String, Object> results = new LinkedHashMap<>();

    /**
     * Perl: $request->source("$channel|$clid") — used by requestCallback to know
     * which CometD channel and client to deliver results to after __autoexecute.
     * Format: "responseChannel|cometdClientId"
     */
    private String source;

    /**
     * Perl: $request->connectionID — the connection the request came on (CLI or Cometd), null for none (JSON-RPC,
     * internal requests). The CLI finds its connection for listen, subscribe and subscribe:N by it and sends no
     * notification back to it; the info menus keep the tree a connection browses into by it.
     */
    private ClientConnection connection;

    /** The request line as Request::new left it (some numbers stringified). Null for internal requests. */
    private List<Object> requestLine;

    /**
     * The verbs the dispatch table matched (Perl: $self->{'_request'}), e.g. ["mixer", "volume"]; empty for a request
     * the table does not know. Null for internal requests (their verbs are the operation's).
     */
    private List<String> terms;

    /** Perl: $self->{'_disconnected_clientid'} — set for needsClient=2 requests without attached client. */
    private String disconnectedClientId;

    /** needsClient of the dispatch entry (Perl: addDispatch): 0 none, 1 a player, 2 also a disconnected one */
    private int needsClient = 1;

    /** whether the matched dispatch entry supports Cometd/CLI subscribe:N auto-execute pushes */
    private boolean subscribable;

    /**
     * The language the client wants the answer in (Perl: languageOverride of the client, or of the request without
     * one — Accept-Language); null: the server's
     */
    private Language language;

    /**
     * Completed when a request that answers later is done (Perl: setStatusProcessing, then setStatusDone — e.g.
     * show answers when its message has ended)
     */
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private final CompletableFuture<Request> finished = new CompletableFuture<>();

    public Request(Player player, Operation operation, Map<String, Object> params) {
        this.operation = operation;
        this.player = player;
        this.params = params;
        this.status = RequestStatus.DISPATCHABLE;
    }

    /** The id of the player the request is for (Perl: $request->clientid); null for none */
    public PlayerId getPlayerId() {
        return player != null ? player.id() : null;
    }

    /** The form of the texts for the player of the request, full without one (Perl: cstring with $request->client) */
    public TextForm textForm() {
        return TextForm.of(player != null ? player.profile() : null);
    }

    /**
     * A fresh request like this one before it ran: the same player, verbs, parameters, function and context, no
     * results — for a subscription that runs its query again (Perl: __autoexecute reruns the stored request; a fresh
     * one each time, so that pushes from different threads share nothing)
     */
    public Request rerun() {
        Request copy = new Request(player, operation != null
                ? Operation.of(operation.getCommand(), operation.getSubCommand(), operation.getSubSubCommand(),
                operation.getIsQuery()) : null, new LinkedHashMap<>(params));
        copy.primaryFunction = primaryFunction;
        copy.source = source;
        copy.connection = connection;
        copy.requestLine = requestLine != null ? new ArrayList<>(requestLine) : null;
        copy.terms = terms;
        copy.disconnectedClientId = disconnectedClientId;
        copy.needsClient = needsClient;
        copy.subscribable = subscribable;
        copy.language = language;
        return copy;
    }

    /**
     * Perl: $request->addResult(key, value) — the value as the code gives it: a whole number is an int/long, a double
     * stays a double (no Perl number form; the clients read numbers as numbers)
     */
    public void addResult(String key, Object value) {
        results.put(key, value);
    }

    /** How a secret is shown (Perl: the password of the CLI login) */
    public static final String MASK = "******";

    /**
     * Masks a secret parameter ({@code @Secret} of an action): in the parameters and in the request line, so that the
     * JSON-RPC echo, the CLI answer, the notifications and the logs never show it.
     * The value must be read before.
     */
    public void hideSecret(String key) {
        if (params.containsKey(key)) params.put(key, MASK);
        if (requestLine != null) {
            requestLine.replaceAll(term -> term instanceof String text && text.startsWith(key + ":") ? key + ":" + MASK : term);
        }
    }

    /** Perl: $request->getResult(key) */
    public Object getResult(String key) {
        return results.get(key);
    }

    /**
     * Perl: $request->addResultLoop($loop, $loopidx, $key, $val) — sets one field of entry
     * $loopidx in the result array $loop, creating array and entry as needed.
     */
    @SuppressWarnings("unchecked")
    public void addResultLoop(String loop, int loopidx, String key, Object value) {
        List<Map<String, Object>> list = (List<Map<String, Object>>) results.computeIfAbsent(loop, k -> new ArrayList<>());
        while (list.size() <= loopidx) list.add(new LinkedHashMap<>());
        list.get(loopidx).put(key, value);
    }

    /** Result of {@link #normalize}. start keeps Perl's original scalar (often a String). */
    public record Normalized(boolean valid, Object start, int end) {
        public int startIndex() {
            return (int) PerlUtils.toNumber(start);
        }
    }

    /** Perl: $request->normalize($from, $numofitems, $count) — Request.pm sub normalize */
    public Normalized normalize(Object from, Object numofitems, int count) {
        Object start = 0;
        int end = 0;
        boolean valid = false;

        if (numofitems == null && from != null) numofitems = count;
        if (PerlUtils.isTrue(numofitems) && count != 0) {
            int lastidx = count - 1;
            if (PerlUtils.toNumber(from) > lastidx) {
                return new Normalized(false, start, end);
            }
            if (PerlUtils.toNumber(from) < 0) {
                from = 0;
            }
            start = from;
            end = (int) (PerlUtils.toNumber(start) + PerlUtils.toNumber(numofitems) - 1);
            if (end > lastidx) {
                end = lastidx;
            }
            valid = true;
        }
        return new Normalized(valid, start, end);
    }

    /** Perl: $request->cleanResults — clears results before __autoexecute re-runs the query. */
    public void clearResults() {
        results.clear();
    }

    /** Perl: $request->addParam(key, value) */
    public void addParam(String key, Object value) {
        params.put(key, value);
    }

    /** Perl: $request->getParamsCopy — a shallow copy of all params */
    public Map<String, Object> getParamsCopy() {
        return new LinkedHashMap<>(params);
    }

    /** Perl: $request->getRequest($idx) — the request verbs */
    public String getRequest(int idx) {
        return switch (idx) {
            case 0 -> operation.getCommand();
            case 1 -> operation.getSubCommand();
            case 2 -> operation.getSubSubCommand();
            default -> null;
        };
    }

    /** Perl: $request->getRequestCount */
    public int getRequestCount() {
        int n = 0;
        while (getRequest(n) != null) n++;
        return n;
    }

    /** Perl: $request->isQuery([[verbs], [verbs], ...]) — each level matches one of its verbs. */
    public boolean isQuery(List<List<String>> possibleNames) {
        if (operation.getIsQuery() == null || !operation.getIsQuery()) return false;
        return isCommand(possibleNames);
    }

    /** Perl: $request->isNotQuery(...) */
    public boolean isNotQuery(List<List<String>> possibleNames) {
        return !isQuery(possibleNames);
    }

    /** Perl: $request->isCommand / __matchingRequest */
    public boolean isCommand(List<List<String>> possibleNames) {
        for (int i = 0; i < possibleNames.size(); i++) {
            if (!possibleNames.get(i).contains(getRequest(i))) return false;
        }
        return true;
    }

    /** Perl: $request->paramUndefinedOrNotOneOf($param, $possibleValues) */
    public boolean paramUndefinedOrNotOneOf(Object param, List<String> possibleValues) {
        if (param == null) return true;
        return !possibleValues.contains(param.toString());
    }

    /** Perl: $request->paramNotOneOfIfDefined($param, $possibleValues) */
    public boolean paramNotOneOfIfDefined(Object param, List<String> possibleValues) {
        if (param == null) return false;
        return !possibleValues.contains(param.toString());
    }

    /** Perl: $request->setResultLoopHash($loop, $loopidx, $hashRef) */
    @SuppressWarnings("unchecked")
    public void setResultLoopHash(String loop, int loopidx, Map<String, Object> hash) {
        List<Map<String, Object>> list = (List<Map<String, Object>>) results.computeIfAbsent(loop, k -> new ArrayList<>());
        while (list.size() <= loopidx) list.add(null);
        list.set(loopidx, hash);
    }

    /**
     * Perl: $request->fixEncoding — utf8::decode on every non-ref param value. This uses each
     * value as a string, so Perl outputs numbers given in JSON-RPC/Comet params as strings
     * afterwards (getParamsCopy, mapping-rules.md 11a).
     */
    public void fixEncoding() {
        params.replaceAll((k, v) -> v instanceof Map || v instanceof List || v instanceof Boolean ? v : PerlUtils.stringify(v));
    }

    /** Perl: $request->getParam(key) — reads from incoming params map. */
    public String getParam(String key) {
        Object v = params != null ? params.get(key) : null;
        return v != null ? v.toString() : null;
    }

    public boolean isStatusError() {
        return status.getCode() > 100;
    }

    /** Perl: setStatus — a request in PROCESSING that becomes DONE (or fails) is finished */
    public void setStatus(RequestStatus status) {
        this.status = status;
        if (status != RequestStatus.PROCESSING && status != RequestStatus.DISPATCHABLE) finished.complete(this);
    }

    /** Perl: isStatusProcessing — the request answers later */
    public boolean isStatusProcessing() {
        return status == RequestStatus.PROCESSING;
    }

    /** The request when it is done: at once unless it is still processing (Perl: setStatusDone of an async request) */
    public CompletableFuture<Request> whenDone() {
        return isStatusProcessing() ? finished : CompletableFuture.completedFuture(this);
    }

    /**
     * Perl: renderAsArray — the request as terms for the CLI: the verbs, the parameters, the results; a key starting
     * with "_" gives its value, "__" nothing, any other "key:value"; a "*_loop" result is unrolled, a list is joined
     * with commas.
     */
    public List<String> renderAsArray() {
        List<String> out = new ArrayList<>();
        if (terms != null) {
            out.addAll(terms);
        } else if (operation != null) {
            for (int i = 0; i < 3 && getRequest(i) != null; i++) out.add(getRequest(i));
        }
        if (params != null) {
            params.forEach((key, value) -> renderTerm(out, key, value));
        }
        results.forEach((key, value) -> {
            if (key.endsWith("_loop") && value instanceof List<?> loop) {
                for (Object item : loop) {
                    if (item instanceof Map<?, ?> hash) hash.forEach((k, v) -> renderTerm(out, String.valueOf(k), v));
                }
            } else {
                renderTerm(out, key, value);
            }
        });
        return out;
    }

    private static void renderTerm(List<String> out, String key, Object value) {
        if (key.startsWith("__")) return;
        String text = renderValue(value);
        out.add(key.startsWith("_") ? text : key + ":" + text);
    }

    /** Perl: a scalar in string form; undef is empty, an array is joined with commas */
    private static String renderValue(Object value) {
        if (value == null) return "";
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object o : list) parts.add(renderValue(o));
            return String.join(",", parts);
        }
        if (value instanceof Boolean b) return b ? "1" : "0";
        return String.valueOf(PerlUtils.stringify(value));
    }

    @Override
    public String toString() {
        return "Request{" +
                "client=" + (player != null ? player.id().value() : null) +
                ", operation=" + operation +
                ", params=" + params +
                ", primaryFunction=" + primaryFunction +
                ", status=" + status +
                '}';
    }
}
