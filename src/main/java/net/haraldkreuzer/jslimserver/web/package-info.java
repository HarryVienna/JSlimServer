/**
 * The HTTP routes besides JSON-RPC and Cometd: the audio stream of the players, the images (covers of the library,
 * the image proxy, the server's own files) and the firmware; the rules of the HTTP boundary (HttpBoundaryConfig).
 * Uses only the core.
 */
@ApplicationModule(displayName = "Web", allowedDependencies = "core :: *")
package net.haraldkreuzer.jslimserver.web;

import org.springframework.modulith.ApplicationModule;
