package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * AAC in ADTS frames, .aac (Perl: Slim::Formats::Movie getTag, the ADTS branch; Audio::Scan 1.02 src/aac.c
 * get_aacinfo, aac_parse_adts — as bundled with LMS 8.3.0): an ID3 tag at the start, the first frame that two more
 * confirm, then all frames for the length and the bitrate.
 */
public final class AacFormat {

    private static final int[] SAMPLE_RATES = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000,
            11025, 8000, 7350, 0, 0, 0};
    private static final int BLOCK_SIZE = 4096;

    private AacFormat() {
    }

    /** What the frames tell */
    private record Adts(long songLengthMs, long bitrate, int samplerate, int channels, String dlnaProfile) {
    }

    /** Perl: Movie getTag for an ADTS file — empty without a length or a bitrate */
    public static Optional<FileMetadata> read(Path file, FileFormats.Options options, boolean withCover)
            throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            if (fileSize < 10) return Optional.empty();
            byte[] head = new byte[10];
            in.seek(0);
            in.readFully(head);
            // Check for ID3 tag
            long audioOffset = Id3Tags.v2Size(head);
            boolean id3 = audioOffset > 0;
            // Find 0xFF sync (in the first block, as Audio::Scan's buffer)
            Optional<Adts> adts = Optional.empty();
            long end = Math.min(fileSize, audioOffset + BLOCK_SIZE);
            byte[] h = new byte[6];
            while (audioOffset + 6 <= end) {
                in.seek(audioOffset);
                in.readFully(h);
                if ((h[0] & 0xff) == 0xFF && (h[1] & 0xF6) == 0xF0) {
                    adts = adts(in, audioOffset, fileSize);
                    if (adts.isPresent()) break;
                }
                audioOffset++;
            }
            if (adts.isEmpty() || adts.get().songLengthMs() <= 0 || adts.get().bitrate() == 0) return Optional.empty();

            Map<String, Object> tags = new LinkedHashMap<>();
            Optional<FileMetadata.Picture> cover = Optional.empty();
            if (id3) {
                tags = Id3Tags.read(in, fileSize, withCover);
                cover = Id3Tags.cover(tags);
                Id3Tags.map(tags, options.tpe2AsAlbumArtist(), false);
            }
            TrackTags.Builder builder = new TrackTags.Builder();
            Id3Tags.addTo(tags, builder);
            // Perl: Movie getTag — TAGVERSION = id3_version of an ADTS file, DLNA_PROFILE = dlna_profile || undef
            FileMetadata.Audio audio = new FileMetadata.Audio(adts.get().songLengthMs(), adts.get().bitrate(),
                    Optional.empty(), adts.get().samplerate(), Optional.empty(), Optional.of(adts.get().channels()),
                    audioOffset, fileSize, Id3Tags.version(tags), Optional.ofNullable(adts.get().dlnaProfile()));
            return Optional.of(new FileMetadata(builder.build(), audio, cover));
        }
    }

    /** Perl: aac_parse_adts — all frames (the first confirmed by the next two); empty if it is no ADTS stream */
    private static Optional<Adts> adts(RandomAccessFile in, long start, long fileSize) throws IOException {
        long audioSize = fileSize - start;
        long pos = start;
        int frames;
        long totalFrameLength = 0;
        int profile = 0, samplerate = 0, channels = 0;
        byte[] h = new byte[6];
        for (frames = 1; ; frames++) {
            if (pos + 6 > fileSize) {
                if (frames < 2) return Optional.empty();
                break;
            }
            in.seek(pos);
            in.readFully(h);
            // check syncword
            if (!((h[0] & 0xff) == 0xFF && (h[1] & 0xF6) == 0xF0)) break;
            if (frames == 1) {
                profile = (h[2] & 0xc0) >> 6;
                samplerate = SAMPLE_RATES[(h[2] & 0x3c) >> 2];
                channels = ((h[2] & 0x1) << 2) | ((h[3] & 0xc0) >> 6);
            }
            int frameLength = frameLength(h);
            if (frames == 1 && pos + frameLength + 10 <= fileSize) {
                byte[] h2 = new byte[6];
                in.seek(pos + frameLength);
                in.readFully(h2);
                if (!same(h2, profile, samplerate, channels)) return Optional.empty();
                int frameLength2 = frameLength(h2);
                if (pos + frameLength + frameLength2 + 10 <= fileSize) {
                    in.seek(pos + frameLength + frameLength2);
                    in.readFully(h2);
                    if (!same(h2, profile, samplerate, channels)) return Optional.empty();
                }
            }
            totalFrameLength += frameLength;
            if (frameLength > audioSize || frameLength == 0) break;
            pos += frameLength;
            audioSize -= frameLength;
            // Avoid looping again if we have a partial frame header
            if (audioSize < 6) break;
        }
        if (frames < 2) return Optional.empty();
        float framesPerSec = (float) samplerate / 1024.0f;
        float bytesPerFrame = (float) totalFrameLength / (float) (frames * 1000);
        int bitrate = (int) (8. * bytesPerFrame * framesPerSec + 0.5);
        float length = framesPerSec != 0 ? (float) frames / framesPerSec : 1;
        String dlnaProfile = dlnaProfile(profile, samplerate, channels, bitrate);
        // Samplerate <= 24000 is AACplus and the samplerate is doubled
        if (samplerate <= 24000) samplerate *= 2;
        return Optional.of(new Adts((long) (length * 1000), bitrate * 1000L, samplerate, channels, dlnaProfile));
    }

    private static int frameLength(byte[] h) {
        return ((h[3] & 0x3) << 11) | ((h[4] & 0xff) << 3) | ((h[5] & 0xff) >> 5);
    }

    /**
     * Audio::Scan 1.02 aac.c aac_parse_adts — only AAC LC (profile 1) from 8 kHz on, by the samplerate of the first
     * frame (before AACplus doubles it), its channels and the average bitrate (kbps); HEAAC_L3_ADTS is not detected
     */
    static String dlnaProfile(int profile, int samplerate, int channels, int bitrateKbps) {
        if (samplerate < 8000 || profile != 1) return null;
        boolean he = samplerate <= 24000;
        if (channels <= 2) {
            if (bitrateKbps <= 192) return he ? "HEAAC_L2_ADTS_320" : "AAC_ADTS_192";
            if (bitrateKbps <= 320) return he ? "HEAAC_L2_ADTS_320" : "AAC_ADTS_320";
            return he ? "HEAAC_L2_ADTS" : "AAC_ADTS";
        }
        if (channels <= 6) return he ? "HEAAC_MULT5_ADTS" : "AAC_MULT5_ADTS";
        return null;
    }

    private static boolean same(byte[] h, int profile, int samplerate, int channels) {
        return (h[0] & 0xff) == 0xFF && (h[1] & 0xF6) == 0xF0 && profile == (h[2] & 0xc0) >> 6
                && samplerate == SAMPLE_RATES[(h[2] & 0x3c) >> 2]
                && channels == (((h[2] & 0x1) << 2) | ((h[3] & 0xc0) >> 6));
    }
}
