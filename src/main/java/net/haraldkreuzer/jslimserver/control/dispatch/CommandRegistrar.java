package net.haraldkreuzer.jslimserver.control.dispatch;

/**
 * Implemented by every LMS request handler bean to register its verbs in the {@link CommandRegistry} at startup.
 */
public interface CommandRegistrar {

    void register(CommandRegistry registry);
}
