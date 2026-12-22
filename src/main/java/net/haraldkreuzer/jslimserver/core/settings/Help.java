package net.haraldkreuzer.jslimserver.core.settings;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A longer explanation of a setting as a string token (Perl: the _DESC strings of the settings pages) */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface Help {

    /** the string token, translated by core.i18n */
    String value();
}
