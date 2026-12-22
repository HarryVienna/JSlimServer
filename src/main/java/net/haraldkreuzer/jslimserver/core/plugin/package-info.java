/**
 * The plugins as the core sees them: a plugin is a
 * package {@code plugins.<name>} that uses the core directly and describes itself with a
 * {@link net.haraldkreuzer.jslimserver.core.plugin.PluginDescriptor} bean; {@link net.haraldkreuzer.jslimserver.core.plugin.Plugins}
 * collects them. A plugin that is off loads none of its working beans
 * ({@link net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin}), its descriptor stays so that it can be
 * switched on again. The core never depends on a plugin.
 */
@NamedInterface("plugin")
package net.haraldkreuzer.jslimserver.core.plugin;

import org.springframework.modulith.NamedInterface;
