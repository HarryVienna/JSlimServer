/**
 * The server's own sounds: the catalog ({@link net.haraldkreuzer.jslimserver.core.tones.Tone}) and the protocol that
 * plays them in a loop ({@link net.haraldkreuzer.jslimserver.core.tones.ToneProtocol}). It does not know the alarm;
 * the alarm offers them as its sounds.
 */
@NamedInterface("tones")
package net.haraldkreuzer.jslimserver.core.tones;

import org.springframework.modulith.NamedInterface;
