/**
 * Optional server extensions ({@code audioscrobbler}, {@code radiobrowser}, ...). Each plugin lives in its own
 * subpackage, depends only on {@code core}, and must not depend on other plugins or adapters.
 */
@ApplicationModule(displayName = "Plugins", allowedDependencies = "core :: *")
package net.haraldkreuzer.jslimserver.plugins;

import org.springframework.modulith.ApplicationModule;
