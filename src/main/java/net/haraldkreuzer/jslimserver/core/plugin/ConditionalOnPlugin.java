package net.haraldkreuzer.jslimserver.core.plugin;

import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The bean belongs to a plugin and is only created when the plugin is on: listed in {@code plugins.enabled} of
 * {@code server.yaml}, or on by default and not listed in {@code plugins.disabled} — read at the start. Goes on the working beans of a plugin, not on its {@link PluginDescriptor}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@Documented
@Conditional(OnPluginCondition.class)
public @interface ConditionalOnPlugin {

    /** the id of the plugin */
    String value();

    /** on until the user switches it off — the same constant as {@link PluginDescriptor#enabledByDefault()} */
    boolean enabledByDefault() default true;
}
