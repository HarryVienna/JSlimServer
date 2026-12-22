package net.haraldkreuzer.jslimserver.core.settings;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The value is one of the values found at a path of the server-wide settings of the same owner, e.g.
 * {@code accounts.username}: the player's account is one of the accounts of the plugin.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface ChoicesFrom {

    /** the path: a list in the server-wide settings, then the component of its entries */
    String value();
}
