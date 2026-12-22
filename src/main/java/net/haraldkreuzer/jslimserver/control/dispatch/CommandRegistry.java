package net.haraldkreuzer.jslimserver.control.dispatch;

import java.util.List;
import java.util.function.Consumer;

/**
 * Target for registering LMS dispatch entries ({@link RequestManager}). Request handlers implement
 * {@link CommandRegistrar} and register their own verbs here without coupling {@code RequestManager} to every handler.
 */
public interface CommandRegistry {

    default Consumer<Request> addDispatch(List<String> terms, int needsClient, int isQuery, int hasTags,
                                          Consumer<Request> function) {
        return addDispatch(terms, needsClient, isQuery, hasTags, false, function);
    }

    Consumer<Request> addDispatch(List<String> terms, int needsClient, int isQuery, int hasTags,
                                  boolean subscribable, Consumer<Request> function);
}
