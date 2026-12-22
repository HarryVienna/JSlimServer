package net.haraldkreuzer.jslimserver.core.format;

import java.util.Optional;

/**
 * What the scan reads from an audio file (Perl: the result of Slim::Formats::*::getTag): its tags, the audio values
 * and the embedded cover.
 *
 * @param tags  the tags under Perl's names
 * @param audio the audio values (Perl: the info tags SECS, BITRATE, RATE, SAMPLESIZE, CHANNELS, VBR_SCALE)
 * @param cover the embedded picture Perl takes as the cover; empty without one
 */
public record FileMetadata(TrackTags tags, Audio audio, Optional<Picture> cover) {

    /**
     * @param songLengthMs whole milliseconds, 0 if not known (Perl: song_length_ms; SECS = it / 1000)
     * @param bitrate      bits per second (Perl: BITRATE)
     * @param vbrScale     Perl: VBR_SCALE — 1, 0 (Ogg/Opus with an equal upper and lower bitrate), or none; the
     *                     bitrate shows as VBR whenever it is set
     * @param samplerate   Perl: RATE
     * @param samplesize   bits per sample, empty for the formats Perl has no SAMPLESIZE for
     * @param channels     empty if not known
     * @param audioOffset  where the audio starts in the file
     * @param fileSize     the size of the file
     * @param tagVersion   the tag formats of the file, e.g. "ID3v2.3.0, ID3v1.1" (Perl: TAGVERSION)
     * @param dlnaProfile  the DLNA profile the audio complies with, e.g. "MP3", "LPCM" (Perl: DLNA_PROFILE)
     */
    public record Audio(long songLengthMs, long bitrate, Optional<Integer> vbrScale, int samplerate, Optional<Integer> samplesize,
                        Optional<Integer> channels, long audioOffset, long fileSize, Optional<String> tagVersion,
                        Optional<String> dlnaProfile) {

        /** Without tag version and DLNA profile (the formats that have neither) */
        public Audio(long songLengthMs, long bitrate, Optional<Integer> vbrScale, int samplerate,
                     Optional<Integer> samplesize, Optional<Integer> channels, long audioOffset, long fileSize) {
            this(songLengthMs, bitrate, vbrScale, samplerate, samplesize, channels, audioOffset, fileSize,
                    Optional.empty(), Optional.empty());
        }

        /** The same values with this tag version and DLNA profile */
        public Audio with(Optional<String> tagVersion, Optional<String> dlnaProfile) {
            return new Audio(songLengthMs, bitrate, vbrScale, samplerate, samplesize, channels, audioOffset, fileSize,
                    tagVersion, dlnaProfile);
        }
    }

    /**
     * An embedded picture (Perl: an entry of ALLPICTURES, the one _addArtworkTags takes).
     *
     * @param type     the picture type (3: the front cover)
     * @param mimeType e.g. image/jpeg
     * @param length   Perl: COVER_LENGTH — the size Audio::Scan reports without reading the artwork
     * @param data     the image, when it was asked for (FileFormats.cover); else empty
     */
    public record Picture(int type, String mimeType, long length, Optional<byte[]> data) {
    }
}
