/**
 * The players' protocol: TCP/UDP 3483, frames, discovery, device profiles, the display rendering and the IR codes.
 * Part of the core: every player speaks it, so it is a package for order, not a module boundary. One direction is a
 * rule: this package uses core.player, core.player does not use this package. The device reaches the player through
 * the narrow interfaces of core.player (DeviceConnection, DeviceVolume, PlayerDevice of core.playback); what this
 * package keeps per player (Display, StreamDevice, FirmwareState) is an attachment of the player (Player.Key). The life
 * of a connection (HELO, frames, heartbeat) is core.connect's, which listens to the server ({@link
 * net.haraldkreuzer.jslimserver.core.slimproto.SlimProtoListener}); {@link
 * net.haraldkreuzer.jslimserver.core.slimproto.SlimProtoServer} and {@link
 * net.haraldkreuzer.jslimserver.core.slimproto.DiscoveryServer} only do the I/O.
 */
@NamedInterface("slimproto")
package net.haraldkreuzer.jslimserver.core.slimproto;

import org.springframework.modulith.NamedInterface;
