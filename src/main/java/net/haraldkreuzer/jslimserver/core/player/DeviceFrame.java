package net.haraldkreuzer.jslimserver.core.player;

/**
 * A frame to the player: its op (four letters) and payload. The bytes are made by core.slimproto (DeviceFrames, the
 * displays); the player only sends them over its {@link DeviceConnection}.
 */
public record DeviceFrame(String op, byte[] payload) {
}
