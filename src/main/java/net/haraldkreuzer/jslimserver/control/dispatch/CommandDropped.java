package net.haraldkreuzer.jslimserver.control.dispatch;

/**
 * A command that started (CommandStarted) had nothing to do: it is not notified, its place among the notifications is
 * given up (Perl: the command returns before setStatusDone, executeDone takes its notification back).
 */
public record CommandDropped(Request request) {
}
