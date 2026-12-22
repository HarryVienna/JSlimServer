package net.haraldkreuzer.jslimserver.core.settings;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A secret: a password or what stands for one. It never leaves the server — the description shows only whether it is
 * set, it is never logged, and in an answer it is masked. A setting holding a secret is changed only by the plugin's
 * actions ({@link ChangedBy}), never directly.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface Secret {
}
