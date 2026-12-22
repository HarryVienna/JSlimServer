package net.haraldkreuzer.jslimserver.control.dispatch;

import org.springframework.context.ApplicationEvent;

/**
 * Perl's notify: published by RequestManager after every executed command and by RequestNotifier for what the core
 * did (Perl: notifyFromArray). Its subscribers are the CLI connections that listen (CliNotifications); the status
 * pushes follow the domain events (StatusPushes).
 */
public class RequestEvent extends ApplicationEvent {
    private final Request request;

    public RequestEvent(Object source, Request request) {
        super(source);
        this.request = request;
    }

    public Request getRequest() {
        return request;
    }
}
