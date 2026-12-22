package net.haraldkreuzer.jslimserver.control.dispatch;

/**
 * A command is about to run (Perl: execute pushes it to @notificationQueue before its function runs, so its
 * notification comes before those of what it causes). The RequestEvent of the command follows when it has run.
 */
public record CommandStarted(Request request) {
}
