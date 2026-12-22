package net.haraldkreuzer.jslimserver.core.format;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Finds byte offsets within audio files for CUE sheet track streaming.
 *
 * Perl equivalent: Slim::Formats::FLAC->findFrameBoundaries() and the
 * byte-rate estimation fallback in Slim::Formats::Playlists::CUE.
 *
 * For FLAC: the frame that holds the requested time (FlacFormat.findFrame,
 * a search over the frame headers, with or without SEEKTABLE).
 *
 * For WAV: linear calculation from the PCM data offset.
 * dataOffset + (startMs * sampleRate / 1000) * blockAlign, aligned to blockAlign.
 */
public class AudioByteSeeker {

    private static final Logger LOGGER = LoggerFactory.getLogger(AudioByteSeeker.class);

    /**
     * Returns the byte offset in the file where playback of a CUE track should start.
     *
     * @param audioFile  path to the FLAC or WAV file
     * @param startMs    start position in milliseconds
     * @return           absolute byte offset in the file, or 0 if detection fails
     */
    public static long findStartByte(Path audioFile, long startMs) {
        if (startMs <= 0) return 0;
        String name = audioFile.getFileName().toString().toLowerCase();
        try {
            if (name.endsWith(".flac")) return Math.max(FlacFormat.findFrame(audioFile, startMs), 0);
            if (name.endsWith(".wav") || name.endsWith(".wave")) return findWavByte(audioFile, startMs);
        } catch (IOException e) {
            LOGGER.warn("Could not find byte offset in {}: {}", audioFile.getFileName(), e.getMessage());
        }
        return 0;
    }

    /**
     * Returns the byte offset just past the last byte that should be sent for this CUE track.
     * Returns -1 to mean "stream until end of file" (used for the last track on a CUE sheet).
     */
    public static long findEndByte(Path audioFile, Long endMs) {
        if (endMs == null) return -1; // last track → stream to EOF
        return findStartByte(audioFile, endMs);
    }

    // -------------------------------------------------------------------------
    // FLAC
    // -------------------------------------------------------------------------

    /**
     * Returns the byte offset of the first audio frame in a FLAC file —
     * i.e. the total size of the "fLaC" marker plus all metadata blocks.
     *
     * This is used by the stream controller to prepend the FLAC header when
     * streaming a mid-file CUE track, so the firmware decoder can initialize
     * from STREAMINFO before receiving the audio frames.
     *
     * Returns 0 if the file is not a valid FLAC file or on any IO error.
     */
    public static long findFlacFirstFramePos(Path flacFile) {
        try (SeekableByteChannel ch = Files.newByteChannel(flacFile)) {
            ByteBuffer buf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN);
            ch.read(buf); buf.flip();
            if (buf.getInt() != 0x664C6143) return 0; // not "fLaC"

            long pos = 4;
            boolean isLast = false;
            while (!isLast) {
                ch.position(pos);
                buf.clear();
                ch.read(buf); buf.flip();
                int h = buf.getInt();
                isLast = (h >>> 31) != 0;
                int blockLen = h & 0x00FFFFFF;
                pos += 4 + blockLen;
            }
            return pos;
        } catch (IOException e) {
            LOGGER.warn("Could not find FLAC first frame position in {}: {}", flacFile.getFileName(), e.getMessage());
            return 0;
        }
    }

    // -------------------------------------------------------------------------
    // WAV
    // -------------------------------------------------------------------------

    /**
     * For PCM WAV files: finds the start of the "data" chunk, reads the fmt
     * chunk (sample rate, channels, bits/sample), and calculates the byte offset
     * for startMs aligned to the block boundary.
     *
     * WAV RIFF structure:
     *   "RIFF" fileSize "WAVE"
     *   Chunks: id(4) size(4,LE) data(size bytes, word-aligned)
     *   Relevant chunks: "fmt " → format info; "data" → audio data
     */
    private static long findWavByte(Path wavFile, long startMs) throws IOException {
        try (SeekableByteChannel ch = Files.newByteChannel(wavFile)) {
            ByteBuffer buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
            ch.read(buf); // skip "RIFF" + size + "WAVE"

            int sampleRate   = 44100;
            int channels     = 2;
            int bitsPerSample = 16;
            long dataOffset  = -1;

            long fileSize = Files.size(wavFile);
            while (ch.position() < fileSize - 8) {
                ByteBuffer chunkHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
                ch.read(chunkHdr); chunkHdr.flip();
                byte[] idBytes = new byte[4];
                chunkHdr.get(idBytes);
                int chunkSize = chunkHdr.getInt();
                String id = new String(idBytes);

                if ("fmt ".equals(id)) {
                    ByteBuffer fmt = ByteBuffer.allocate(Math.min(chunkSize, 16)).order(ByteOrder.LITTLE_ENDIAN);
                    ch.read(fmt); fmt.flip();
                    fmt.getShort();                  // audioFormat (1=PCM)
                    channels      = fmt.getShort() & 0xFFFF;
                    sampleRate    = fmt.getInt();
                    fmt.getInt();                    // byteRate
                    fmt.getShort();                  // blockAlign
                    bitsPerSample = fmt.getShort() & 0xFFFF;
                    if (chunkSize > 16) ch.position(ch.position() + chunkSize - 16);
                } else if ("data".equals(id)) {
                    dataOffset = ch.position();
                    break;
                } else {
                    // Skip unknown chunk (RIFF chunks are word-aligned).
                    ch.position(ch.position() + chunkSize + (chunkSize % 2));
                }
            }

            if (dataOffset < 0) {
                LOGGER.warn("{}: could not find WAV data chunk", wavFile.getFileName());
                return 0;
            }

            int blockAlign = channels * (bitsPerSample / 8);
            if (blockAlign <= 0) blockAlign = 4; // safe fallback
            long startByte = startMs * sampleRate / 1000L * blockAlign;
            startByte -= startByte % blockAlign; // align to block boundary
            return dataOffset + startByte;
        }
    }
}
