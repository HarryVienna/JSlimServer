package net.haraldkreuzer.jslimserver.control.dispatch;

import lombok.Getter;

import java.util.List;
import java.util.function.Consumer;

/**
 * One leaf entry of the dispatch table.
 * Perl: [ \@params, needsClient, isQuery, hasTags, \&func ] in Request.pm addDispatch().
 */
@Getter
public class DispatchEntry {
    /** Perl: names of the positional parameters, e.g. ['_index', '_quantity'] or ['?']. */
    private final List<String> params;
    private final int needsClient;
    private final int isQuery;
    private final int hasTags;
    private final boolean subscribable;
    /** null for notification-only entries (Perl: undef). */
    private final Consumer<Request> function;

    public DispatchEntry(List<String> params, int needsClient, int isQuery, int hasTags,
                         boolean subscribable, Consumer<Request> function) {
        this.params = params;
        this.needsClient = needsClient;
        this.isQuery = isQuery;
        this.hasTags = hasTags;
        this.subscribable = subscribable;
        this.function = function;
    }
}
