/**
 * The domain: player (one mailbox per player) with its protocol SlimProto, playback engine, play queue with local and
 * remote entries, library, alarm, settings, typed commands and domain events, streaming chain. Knows neither LMS-JSON
 * nor HTTP. Depends on nothing.
 */
@ApplicationModule(displayName = "Core", allowedDependencies = {})
package net.haraldkreuzer.jslimserver.core;

import org.springframework.modulith.ApplicationModule;
