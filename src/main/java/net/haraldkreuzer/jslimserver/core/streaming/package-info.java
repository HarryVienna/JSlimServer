/**
 * Remote sources: resolving a URL to the audio stream (redirects, playlist formats) and
 * reading it for the proxy with the ICY metadata taken out. Perl: Slim::Utils::Scanner::Remote,
 * Slim::Player::Protocols::HTTP(S), Slim::Formats::Playlists::M3U/PLS.
 */
@NamedInterface("streaming")
package net.haraldkreuzer.jslimserver.core.streaming;

import org.springframework.modulith.NamedInterface;
