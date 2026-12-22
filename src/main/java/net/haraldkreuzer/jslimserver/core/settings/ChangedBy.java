package net.haraldkreuzer.jslimserver.core.settings;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A list that only the owner's actions change: entries are added and removed by these actions, not set directly —
 * required for a list whose entries hold a {@link Secret}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface ChangedBy {

    /** the action that adds an entry */
    String add();

    /** the action that removes an entry */
    String remove();
}
