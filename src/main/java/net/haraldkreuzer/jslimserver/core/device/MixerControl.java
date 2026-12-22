package net.haraldkreuzer.jslimserver.core.device;

/**
 * The tone controls of a player's mixer, each within the range of the device (Perl: the mixer entities bass, treble,
 * pitch and stereoxl of mixerCommand; the volume and the muting are commands of their own).
 */
public enum MixerControl {
    BASS, TREBLE, PITCH, STEREO_XL
}
