package net.haraldkreuzer.jslimserver.core.settings;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * What it means when an optional setting has no value, as a string token a form shows for "none" — e.g. "never" for
 * the time after which an alarm stops by itself. Without it, a form shows its own word for none.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface NoneLabel {

    /** the string token, translated by core.i18n */
    String value();
}
