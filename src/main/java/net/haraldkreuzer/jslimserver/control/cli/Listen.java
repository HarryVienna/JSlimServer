package net.haraldkreuzer.jslimserver.control.cli;

import net.haraldkreuzer.jslimserver.control.dispatch.Request;

import java.util.List;

/**
 * Which notifications a CLI connection gets (Perl: $connections{…}{'subscribe'}{'listen'} — '*' for everything, or
 * [[cmd1, cmd2, …]] for some commands). A connection without one gets none.
 */
sealed interface Listen {

    /** Whether the notification goes to the connection */
    boolean wants(Request notification);

    /** Perl: listen 1 — '*' */
    record All() implements Listen {
        @Override
        public boolean wants(Request notification) {
            return true;
        }
    }

    /** Perl: subscribe cmd1,cmd2 — the first verb of the notification is one of them ($request->isCommand) */
    record Commands(List<String> commands) implements Listen {
        public Commands {
            commands = List.copyOf(commands);
        }

        @Override
        public boolean wants(Request notification) {
            return notification.isCommand(List.of(commands));
        }
    }
}
