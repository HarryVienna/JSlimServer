/**
 * Remote control over the LMS protocol: JSON-RPC, Cometd, TCP CLI, Jive menus, command dispatch, and LMS preference
 * mappings on top of {@code core}. Depends only on {@code core}.
 */
@ApplicationModule(displayName = "Control", allowedDependencies = "core :: *")
package net.haraldkreuzer.jslimserver.control;

import org.springframework.modulith.ApplicationModule;
