package net.haraldkreuzer.jslimserver.core.plugin;

import java.util.List;
import java.util.Map;

/** What an action of a plugin did */
public sealed interface ActionResult {

    /**
     * Done.
     *
     * @param messageToken what to tell the user, a string token; null: nothing
     * @param args         the values of the token's %s
     */
    record Done(String messageToken, List<Object> args) implements ActionResult {
        public Done {
            args = List.copyOf(args);
        }

        public Done(String messageToken) {
            this(messageToken, List.of());
        }
    }

    /**
     * Not done.
     *
     * @param messageToken why, a string token
     * @param args         the values of the token's %s
     * @param fieldErrors  the parameter that caused it, with a string token each — the client shows it at the field
     */
    record Failed(String messageToken, List<Object> args, Map<String, String> fieldErrors) implements ActionResult {
        public Failed {
            args = List.copyOf(args);
            fieldErrors = Map.copyOf(fieldErrors);
        }

        public Failed(String messageToken) {
            this(messageToken, List.of(), Map.of());
        }
    }
}
