package net.haraldkreuzer.jslimserver.core.settings;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.temporal.ChronoUnit;

/**
 * The unit in which a user sees and enters a duration, e.g. minutes for the snooze of an alarm; without it, seconds.
 * The value stays a duration: the unit is only how a form shows it, its limits included.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface InUnit {

    ChronoUnit value();
}
