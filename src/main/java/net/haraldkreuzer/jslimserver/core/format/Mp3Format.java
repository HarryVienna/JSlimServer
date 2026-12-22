package net.haraldkreuzer.jslimserver.core.format;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The MP3 format: the values Slim::Formats::MP3 takes from Audio::Scan (song_length_ms,
 * bitrate, vbr) and seeking (Slim::Formats::MP3 findFrameBoundaries, getInitialAudioBlock), ported from
 * Audio::Scan 1.02 src/mp3.c (_mp3_parse, _parse_xing, _mp3_get_average_bitrate, _decode_mp3_frame,
 * mp3_find_frame) and src/common.c (_check_buf), as bundled with LMS 8.3.0. For VBR files without a Xing header
 * Audio::Scan averages all frames (other readers take the first frame's bitrate — durations differ a lot then).
 * The buffer handling is copied as is, because it decides which bytes are counted as frames.
 */
public final class Mp3Format {

    /**
     * @param songLengthMs 0 if Audio::Scan finds no frames (Perl then stores no SECS)
     * @param bitrate      bits per second
     * @param audioOffset  where the first frame starts (after the ID3 tag)
     * @param xingBytes    the stream size of the Xing header, 0 without
     * @param xingToc      the 100 entries of the Xing table of contents, null without
     */
    /**
     * @param dlnaProfile Perl: dlna_profile — MP3 or MP3X if the file complies, else null
     */
    public record Info(long songLengthMs, long bitrate, boolean vbr, int samplerate, int channels,
                       long audioOffset, long fileSize, long xingBytes, int[] xingToc, String dlnaProfile) {
    }

    /**
     * Audio::Scan 1.02 mp3.c _is_mp3x_profile, _is_mp3_profile — of the first frame and the bitrate of the file
     * (kbps): MP3X for MPEG1/2 layer III at 16, 22.05 or 24 kHz and 8–320 kbps, MP3 for MPEG1 layer III at 32, 44.1 or
     * 48 kHz and 32–320 kbps, else none
     */
    static String dlnaProfile(int mpegID, int layerID, int samplerate, long bitrateKbps) {
        if (layerID != LAYER3_ID) return null;
        if ((mpegID == MPEG1_ID || mpegID == MPEG2_ID) && (samplerate == 16000 || samplerate == 22050
                || samplerate == 24000) && bitrateKbps >= 8 && bitrateKbps <= 320) return "MP3X";
        if (mpegID == MPEG1_ID && (samplerate == 32000 || samplerate == 44100 || samplerate == 48000)
                && bitrateKbps >= 32 && bitrateKbps <= 320) return "MP3";
        return null;
    }

    private static final int MP3_BLOCK_SIZE = 4096;

    private static final int ILLEGAL_MPEG_ID = 1, MPEG1_ID = 3, MPEG2_ID = 2, MPEG25_ID = 0;
    private static final int ILLEGAL_LAYER_ID = 0, LAYER1_ID = 3, LAYER2_ID = 2, LAYER3_ID = 1;
    private static final int ILLEGAL_SR = 3, MODE_MONO = 3;
    private static final int XING_FRAMES = 0x01, XING_BYTES = 0x02, XING_TOC = 0x04, XING_QUALITY = 0x08;
    private static final int CBR = 1, ABR = 2, VBR = 3;

    private static final int[][][] BITRATE_MAP = {
        { {0}, // MPEG2.5
          {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0},
          {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0},
          {0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256, 0} },
        { {0} },
        { {0}, // MPEG2
          {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0},
          {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0},
          {0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256, 0} },
        { {0}, // MPEG1
          {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0},
          {0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 0},
          {0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448, 0} },
    };

    private static final int[] SAMPLE_RATE_TBL = {44100, 48000, 32000, 0};

    private Mp3Format() {
    }

    /** mp3.h struct mp3frame (the fields used here) */
    private static final class Frame {
        int mpegID, layerID, bitrateIndex, samplingrateIndex, mode;
        boolean padding;
        int samplerate, channels, bitrateKbps, samplesPerFrame, bytesPerSlot, frameSize;
    }

    /** common.c Buffer + _check_buf on a file */
    private static final class Buf {
        private final RandomAccessFile in;
        private byte[] data = new byte[0];
        private int pos;

        Buf(RandomAccessFile in) {
            this.in = in;
        }

        int len() { return data.length - pos; }
        int get(int i) { return data[pos + i] & 0xff; }
        byte[] bytes(int n) { return Arrays.copyOfRange(data, pos, pos + n); }
        void consume(int n) { pos += Math.min(n, len()); }
        void clear() { data = new byte[0]; pos = 0; }

        int getChar() { int v = get(0); consume(1); return v; }
        int getShort() { int v = (get(0) << 8) | get(1); consume(2); return v; }
        long getInt() {
            long v = ((long) get(0) << 24) | (get(1) << 16) | (get(2) << 8) | get(3);
            consume(4);
            return v;
        }

        /** _check_buf: make sure min_wanted bytes are buffered, reading up to max_wanted */
        boolean check(int minWanted, int maxWanted) throws IOException {
            if (len() >= minWanted) return true;
            if (minWanted > maxWanted) maxWanted = minWanted;
            int actualWanted = maxWanted - len();
            byte[] tmp = new byte[actualWanted];
            int read = in.read(tmp);
            if (read <= 0) return false;
            byte[] merged = new byte[len() + read];
            System.arraycopy(data, pos, merged, 0, len());
            System.arraycopy(tmp, 0, merged, len(), read);
            data = merged;
            pos = 0;
            return len() >= minWanted;
        }
    }

    /** _decode_mp3_frame — null if the header is not valid */
    private static Frame decode(Buf buf, int offset) {
        long header32 = ((long) buf.get(offset) << 24) | (buf.get(offset + 1) << 16)
                | (buf.get(offset + 2) << 8) | buf.get(offset + 3);
        Frame f = new Frame();
        f.mpegID            = (int) (header32 >> 19) & 3;
        f.layerID           = (int) (header32 >> 17) & 3;
        f.bitrateIndex      = (int) (header32 >> 12) & 0xF;
        f.samplingrateIndex = (int) (header32 >> 10) & 3;
        f.padding           = (header32 & 0x00000200) != 0;
        f.mode              = (int) (header32 >> 6) & 3;

        boolean valid = f.mpegID != ILLEGAL_MPEG_ID && f.layerID != ILLEGAL_LAYER_ID
                && f.bitrateIndex != 0 && f.bitrateIndex != 15 && f.samplingrateIndex != ILLEGAL_SR;
        if (!valid) return null;

        f.samplerate = SAMPLE_RATE_TBL[f.samplingrateIndex];
        if (f.mpegID == MPEG2_ID) f.samplerate >>= 1;  // 16,22,48 kHz
        if (f.mpegID == MPEG25_ID) f.samplerate >>= 2; // 8,11,24 kHz

        f.channels = f.mode == MODE_MONO ? 1 : 2;
        int[] rates = BITRATE_MAP[f.mpegID][f.layerID];
        f.bitrateKbps = f.bitrateIndex < rates.length ? rates[f.bitrateIndex] : 0;

        if (f.layerID == LAYER1_ID) {
            f.samplesPerFrame = 384;
            f.bytesPerSlot = 4;
        } else {
            f.samplesPerFrame = (f.mpegID == MPEG1_ID || f.layerID == LAYER2_ID) ? 1152 : 576;
            f.bytesPerSlot = 1;
        }

        f.frameSize = ((f.bitrateKbps * 125) * f.samplesPerFrame) / f.samplerate;
        if (f.bytesPerSlot > 1) f.frameSize -= f.frameSize % f.bytesPerSlot;
        if (f.padding) f.frameSize += f.bytesPerSlot;
        return f;
    }

    /** mp3.h struct xingframe (the fields used here) */
    private static final class Xing {
        long xingFrames, xingBytes, vbriFrames, vbriBytes;
        int[] toc;
        boolean lameTag;
        int lameAbrRate, lameEncoderDelay, lameEncoderPadding, lamePreset;
    }

    /**
     * mp3_find_frame with a time — the byte offset of the first frame at timeMs (Xing table of contents, else the
     * bitrate), -1 if there is none. Perl: Slim::Formats::MP3::findFrameBoundaries($fh, undef, $time).
     */
    public static long findFrame(Path file, long timeMs) throws IOException {
        Info mp3 = parse(file);
        if (mp3 == null || mp3.songLengthMs() == 0 || timeMs >= mp3.songLengthMs()) return -1;

        long frameOffset;
        if (mp3.xingToc() != null) {
            // Use Xing TOC: interpolate between 2 TOC points
            float percent = (timeMs * 1.0f / mp3.songLengthMs()) * 100;
            int ipercent = Math.min((int) percent, 99);
            int tva = mp3.xingToc()[ipercent];
            int tvb = ipercent < 99 ? mp3.xingToc()[ipercent + 1] : 256;
            float tvx = tva + (tvb - tva) * (percent - ipercent);

            frameOffset = (long) ((1.0 / 256.0) * tvx * mp3.xingBytes()) + mp3.audioOffset();

            // Don't return offset == audio_offset, because that would be the Xing frame
            if (frameOffset == mp3.audioOffset()) frameOffset += 1;
        } else {
            // calculate offset using bitrate (Audio::Scan: kbit/s / 8 = bytes per ms)
            float bytesPerMs = mp3.bitrate() / 1000 / 8.0f;
            frameOffset = (long) (bytesPerMs * timeMs) + mp3.audioOffset();
        }
        return nextFrame(file, mp3, frameOffset);
    }

    /**
     * mp3_find_frame with a negative offset — the first frame at or after a byte offset (never inside the ID3 tag),
     * -1 if there is none. Perl: getInitialAudioBlock finds the second frame with audio_offset + 1.
     */
    public static long findFrameAfter(Path file, long byteOffset) throws IOException {
        Info mp3 = parse(file);
        if (mp3 == null || mp3.songLengthMs() == 0) return -1;
        return nextFrame(file, mp3, Math.max(byteOffset, mp3.audioOffset()));
    }

    /** The search of mp3_find_frame: the next 0xFF sync with a valid frame header within one block */
    private static long nextFrame(Path file, Info mp3, long frameOffset) throws IOException {
        // If frame_offset is too near the end of the file we won't find a valid frame
        // so require offset to be at least 1000 bytes from the end of the file
        if (mp3.fileSize() - frameOffset < 1000) {
            frameOffset = Math.max(0, frameOffset - (1000 - (mp3.fileSize() - frameOffset)));
        }

        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(frameOffset);
            Buf buf = new Buf(in);
            if (!buf.check(4, MP3_BLOCK_SIZE)) return -1;
            int bufferLen = buf.len();

            // Find 0xFF sync and verify it's a valid mp3 frame header
            while (buf.len() >= 4 && !(buf.get(0) == 0xFF && decode(buf, 0) != null)) {
                buf.consume(1);
            }

            // Didn't find a valid frame, probably too near the end of the file
            if (buf.len() < 4) return -1;
            return frameOffset + bufferLen - buf.len();
        }
    }

    /**
     * Perl: Slim::Formats::MP3 getTag — the ID3 tags with Perl's names and the audio values; empty without a frame
     * ("return unless $info->{song_length_ms}").
     */
    public static Optional<FileMetadata> read(Path file, FileFormats.Options options, boolean withCover)
            throws IOException {
        Info info = parse(file);
        if (info == null || info.songLengthMs() <= 0) return Optional.empty();
        Map<String, Object> tags = new LinkedHashMap<>();
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            // Perl: get_mp3tags — an APE tag first (its names as they are, the ID3 names win; its cover unused)
            if (in.length() >= 160) {
                ApeTags.read(in, false).forEach((key, value) -> {
                    if (!(value instanceof ApeTags.Cover)) tags.put(key, value);
                });
            }
            tags.putAll(Id3Tags.read(in, in.length(), withCover));
        }
        // map the existing tag names to the expected tag names
        Id3Tags.map(tags, options.tpe2AsAlbumArtist(), false);
        TrackTags.Builder builder = new TrackTags.Builder();
        Id3Tags.addTo(tags, builder);
        // Map info into tags: CHANNELS = stereo ? 2 : 1, VBR_SCALE 1 if vbr, no SAMPLESIZE
        // Perl: TAGVERSION = id3_version, DLNA_PROFILE = dlna_profile || undef
        FileMetadata.Audio audio = new FileMetadata.Audio(info.songLengthMs(), info.bitrate(),
                info.vbr() ? Optional.of(1) : Optional.empty(),
                info.samplerate(), Optional.empty(), Optional.of(info.channels() == 1 ? 1 : 2),
                info.audioOffset(), info.fileSize(), Id3Tags.version(tags),
                Optional.ofNullable(info.dlnaProfile()));
        return Optional.of(new FileMetadata(builder.build(), audio, Id3Tags.cover(tags)));
    }

    /** _mp3_parse — null if no MP3 frame was found (Perl: no song_length_ms) */
    public static Info parse(Path file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            Buf buf = new Buf(in);
            long fileSize = in.length();
            long audioOffset = 0;

            if (!buf.check(10, MP3_BLOCK_SIZE)) return null;

            long id3Size = Id3Tags.v2Size(buf.bytes(10));
            if (id3Size > 0) {
                // found an ID3 header... _mp3_skip: always seek past the ID3 tags
                if (buf.len() >= id3Size) {
                    buf.consume((int) id3Size);
                } else {
                    in.seek(in.getFilePointer() + (id3Size - buf.len()));
                    buf.clear();
                }
                if (!buf.check(4, MP3_BLOCK_SIZE)) return null;
                audioOffset += id3Size;
            }

            // Find an MP3 frame
            Frame frame = null;
            boolean found = false;
            while (!found && buf.len() > 0) {
                while (buf.get(0) != 0xFF) {
                    buf.consume(1);
                    audioOffset++;
                    if (buf.len() == 0) {
                        if (audioOffset >= fileSize - 4) return null; // No audio frames in file
                        if (!buf.check(4, MP3_BLOCK_SIZE)) return null;
                    }
                }

                // Make sure we have 4 bytes
                if (!buf.check(4, MP3_BLOCK_SIZE)) return null;

                frame = decode(buf, 0);
                if (frame != null) {
                    // Need the whole frame to consider it valid
                    if (buf.check(frame.frameSize, MP3_BLOCK_SIZE)) {
                        Frame frame2 = null;
                        boolean ok2 = !buf.check(frame.frameSize + 4, MP3_BLOCK_SIZE)
                                || ((frame2 = decode(buf, frame.frameSize)) != null
                                    && frame.samplerate == frame2.samplerate && frame.channels == frame2.channels);
                        int size2 = frame2 != null ? frame2.frameSize : 0;
                        boolean ok3 = ok2 && (!buf.check(frame.frameSize + size2 + 4, MP3_BLOCK_SIZE)
                                || (decode(buf, frame.frameSize + size2) instanceof Frame frame3
                                    && frame.samplerate == frame3.samplerate && frame.channels == frame3.channels));
                        found = ok3;
                    }
                }

                if (!found) {
                    // Not a valid frame, stray 0xFF
                    buf.consume(1);
                    audioOffset++;
                }
            }
            if (!found) return null;

            long audioSize = fileSize - audioOffset;
            Frame first = frame;

            // now check for Xing/Info/VBRI/LAME headers
            Xing xing = new Xing();
            int vbr = 0;
            int xingOffset = 4 + (first.mpegID == MPEG1_ID ? (first.channels == 2 ? 32 : 17) : (first.channels == 2 ? 17 : 9));
            if (!buf.check(4 + xingOffset, MP3_BLOCK_SIZE)) return null;
            buf.consume(xingOffset);

            if ((buf.get(0) == 'X' || buf.get(0) == 'I')
                    && ((buf.get(1) == 'i' && buf.get(2) == 'n' && buf.get(3) == 'g')
                        || (buf.get(1) == 'n' && buf.get(2) == 'f' && buf.get(3) == 'o'))) {
                if (!buf.check(160, MP3_BLOCK_SIZE)) return null;

                // It's VBR if tag is Xing, and CBR if Info
                vbr = buf.get(1) == 'i' ? VBR : CBR;
                buf.consume(4);

                long flags = buf.getInt();
                if ((flags & XING_FRAMES) != 0) xing.xingFrames = buf.getInt();
                if ((flags & XING_BYTES) != 0) xing.xingBytes = buf.getInt();
                if ((flags & XING_TOC) != 0) {
                    xing.toc = new int[100];
                    for (int i = 0; i < 100; i++) xing.toc[i] = buf.get(i);
                    buf.consume(100);
                }
                if ((flags & XING_QUALITY) != 0) buf.getInt();

                // LAME tag
                if (buf.get(0) == 'L' && buf.get(1) == 'A' && buf.get(2) == 'M' && buf.get(3) == 'E') {
                    xing.lameTag = true;
                    int vbrMethod = buf.get(9) & 15; // revision/vbr method byte after the 9 byte version
                    buf.consume(10);
                    vbr = switch (vbrMethod) {
                        case 1, 8 -> CBR;
                        case 2, 9 -> ABR;
                        default -> VBR;
                    };

                    buf.getChar();   // lowpass
                    buf.consume(4);  // Skip peak

                    // Replay Gain — Audio::Scan's "continue" skips the 2 byte consume for unknown gain types
                    for (int i = 0; i < 2; i++) {
                        int b0 = buf.get(0);
                        int origin = (b0 >> 2) & 0x7;
                        if (origin != 0) {
                            int gt = b0 >> 5;
                            if (gt != 1 && gt != 2) continue;
                        }
                        buf.consume(2);
                    }

                    buf.consume(1); // Skip encoding flags
                    xing.lameAbrRate = buf.getChar(); // ABR rate/VBR minimum

                    // Encoder delay/padding
                    int b0 = buf.get(0), b1 = buf.get(1), b2 = buf.get(2);
                    xing.lameEncoderDelay = (b0 << 4) | (b1 >> 4);
                    xing.lameEncoderPadding = ((b1 << 8) | b2) & 0xfff;
                    if (xing.lameEncoderDelay < 0 || xing.lameEncoderDelay > 3000) xing.lameEncoderDelay = -1;
                    if (xing.lameEncoderPadding < 0 || xing.lameEncoderPadding > 3000) xing.lameEncoderPadding = -1;
                    buf.consume(3);

                    buf.consume(1); // Misc
                    buf.consume(1); // MP3 Gain
                    xing.lamePreset = ((buf.get(0) << 8) | buf.get(1)) & 0x7ff; // Preset/Surround
                    buf.consume(2);
                }
            }
            // Check for VBRI header from Fhg encoders
            else if (buf.get(0) == 'V' && buf.get(1) == 'B' && buf.get(2) == 'R' && buf.get(3) == 'I') {
                vbr = VBR;
                if (!buf.check(14, MP3_BLOCK_SIZE)) return null;
                buf.consume(6);   // Skip tag and version ID
                buf.getShort();   // delay
                buf.getShort();   // quality
                xing.vbriBytes = buf.getInt();
                xing.vbriFrames = buf.getInt();
            }

            long bitrate = 0;

            // use LAME CBR/ABR value for bitrate if available
            if ((vbr == CBR || vbr == ABR) && xing.lameAbrRate != 0) {
                if (xing.lameAbrRate >= 255) {
                    // ABR rate field only codes up to 255, use preset value instead
                    if (xing.lamePreset <= 320) bitrate = xing.lamePreset;
                } else {
                    bitrate = xing.lameAbrRate;
                }
            }

            float mfs = (float) first.samplerate / (first.mpegID == MPEG2_ID || first.mpegID == MPEG25_ID ? 72000f : 144000f);
            // Or if we have a Xing header, use it to determine bitrate
            if (bitrate == 0 && xing.xingFrames != 0 && xing.xingBytes != 0) {
                bitrate = (long) ((xing.xingBytes / xing.xingFrames) * mfs);
            }
            // Or use VBRI header
            else if (xing.vbriFrames != 0 && xing.vbriBytes != 0) {
                bitrate = (long) ((xing.vbriBytes / xing.vbriFrames) * mfs);
            }

            // check if last 128 bytes is ID3v1.0 or ID3v1.1 tag
            if (fileSize >= 128) {
                byte[] tag = new byte[4];
                in.seek(fileSize - 128);
                if (in.read(tag) == 4 && tag[0] == 'T' && tag[1] == 'A' && tag[2] == 'G') {
                    audioSize -= 128;
                }
            }

            // If we don't know the bitrate from Xing/LAME/VBRI, calculate average
            if (bitrate == 0) {
                bitrate = averageBitrate(in, buf, audioOffset, audioSize);
                if (bitrate <= 0) {
                    // Couldn't determine bitrate, just use the bitrate of the frame we parsed
                    bitrate = first.bitrateKbps;
                }
            }

            long songLengthMs;
            if (xing.xingFrames != 0) {
                long totalSamples = xing.xingFrames * first.samplesPerFrame;
                if (xing.lameTag) {
                    // subtract delay/padding to get accurate sample count
                    totalSamples -= (xing.lameEncoderDelay + xing.lameEncoderPadding);
                }
                songLengthMs = (long) (totalSamples * 1000. / first.samplerate);
            } else if (xing.vbriFrames != 0) {
                songLengthMs = (long) (xing.vbriFrames * first.samplesPerFrame * 1000. / first.samplerate);
            } else {
                songLengthMs = (long) (audioSize * 8. / bitrate);
            }

            return new Info(songLengthMs, bitrate * 1000, vbr == ABR || vbr == VBR, first.samplerate, first.channels,
                    audioOffset, fileSize, xing.xingBytes, xing.toc,
                    dlnaProfile(first.mpegID, first.layerID, first.samplerate, bitrate));
        }
    }

    /**
     * _mp3_get_average_bitrate — average bitrate of all frames; after 20 frames with the same bitrate the
     * file is taken as CBR. "done" counts the buffer length per read like the C code (leftovers included).
     */
    private static long averageBitrate(RandomAccessFile in, Buf buf, long offset, long audioSize) throws IOException {
        int frameCount = 0;
        long bitrateTotal = 0;
        long done = 0;
        int wrapSkip = 0;
        int prevBitrate = 0;
        boolean vbr = false;

        buf.clear();
        in.seek(offset);

        outer:
        while (done < audioSize - 4) {
            // Buffer size is optimized for a possible common case: 20 frames of 192kbps CBR
            if (!buf.check(4, MP3_BLOCK_SIZE * 3)) {
                return -1;
            }

            done += buf.len();

            if (wrapSkip != 0) {
                // Skip rest of frame from last buffer
                buf.consume(wrapSkip);
                wrapSkip = 0;
            }

            while (buf.len() >= 4) {
                while (buf.get(0) != 0xFF) {
                    buf.consume(1);
                    if (buf.len() < 4) break outer; // ran out of data
                }

                Frame frame = decode(buf, 0);
                if (frame != null) {
                    frameCount++;
                    bitrateTotal += frame.bitrateKbps;

                    if (!vbr) {
                        // If we see the bitrate changing, we have a VBR file, and read the entire file.
                        // Otherwise, if we see 20 frames with the same bitrate, assume CBR and stop
                        if (prevBitrate > 0 && prevBitrate != frame.bitrateKbps) {
                            vbr = true;
                        } else {
                            if (frameCount > 20) break outer;
                            prevBitrate = frame.bitrateKbps;
                        }
                    }

                    if (frame.frameSize > buf.len()) {
                        // Partial frame in buffer
                        wrapSkip = frame.frameSize - buf.len();
                        buf.consume(buf.len());
                    } else {
                        buf.consume(frame.frameSize);
                    }
                } else {
                    // Not a valid frame, stray 0xFF
                    buf.consume(1);
                }
            }
        }

        if (frameCount == 0) return -1;
        // C: static short, int division
        return (short) (bitrateTotal / frameCount);
    }
}
