/**
 * A player connects: the life of its SlimProto connection ({@link
 * net.haraldkreuzer.jslimserver.core.connect.PlayerConnections} — HELO, frames, heartbeat, close) and what starts with
 * it, in the order of the LMS: its device, its display and screens, its alarms, its inputs, its firmware. The top
 * layer of the core: it uses the packages below it, none uses it.
 */
@NamedInterface("connect")
package net.haraldkreuzer.jslimserver.core.connect;

import org.springframework.modulith.NamedInterface;
