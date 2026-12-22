/**
 * The player aggregate: {@link net.haraldkreuzer.jslimserver.core.player.Players} and each
 * {@link net.haraldkreuzer.jslimserver.core.player.Player} with its profile, its settings, its playback and the state
 * of the running player; the commands ({@link net.haraldkreuzer.jslimserver.core.player.PlayerControl}), the status
 * ({@link net.haraldkreuzer.jslimserver.core.player.PlayerQueries}), fades and forgetting. Every access that changes a
 * player runs through its {@link net.haraldkreuzer.jslimserver.core.device.PlayerMailbox}.
 * <p>
 * The aggregate knows neither its protocol nor the features (checked by ModularityTest):
 * the device only through narrow interfaces ({@link net.haraldkreuzer.jslimserver.core.player.DeviceConnection},
 * {@link net.haraldkreuzer.jslimserver.core.player.DeviceVolume}, PlayerDevice of core.playback), and what the other
 * packages keep per player is an attachment under a {@link net.haraldkreuzer.jslimserver.core.player.Player.Key} they
 * define.
 */
@NamedInterface("player")
package net.haraldkreuzer.jslimserver.core.player;

import org.springframework.modulith.NamedInterface;
