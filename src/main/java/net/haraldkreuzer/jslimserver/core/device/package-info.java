/**
 * What a player is, without its state: its id ({@link net.haraldkreuzer.jslimserver.core.device.PlayerId}), the kind
 * of device and what it can do ({@link net.haraldkreuzer.jslimserver.core.device.DeviceProfile}, its mixer and volume
 * curve), and its thread: the {@link net.haraldkreuzer.jslimserver.core.device.PlayerMailbox} every change of the
 * player runs through. The lowest layer above util: every package of the core may use it, it uses none of the core.
 */
@NamedInterface("device")
package net.haraldkreuzer.jslimserver.core.device;

import org.springframework.modulith.NamedInterface;
