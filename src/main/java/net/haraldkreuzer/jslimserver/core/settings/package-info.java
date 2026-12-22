/**
 * The typed settings: each owner — server, player, alarm, a plugin — describes its settings as an immutable
 * record with defaults and constraints ({@link net.haraldkreuzer.jslimserver.core.settings.SettingsArea}); one store
 * loads, checks, stores and reports them all alike
 * ({@link net.haraldkreuzer.jslimserver.core.settings.SettingsStore}). Changes are domain events. The LMS names of the
 * prefs exist only in control.
 */
@NamedInterface("settings")
package net.haraldkreuzer.jslimserver.core.settings;

import org.springframework.modulith.NamedInterface;
