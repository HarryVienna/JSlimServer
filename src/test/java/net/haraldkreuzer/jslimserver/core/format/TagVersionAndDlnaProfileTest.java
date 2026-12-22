package net.haraldkreuzer.jslimserver.core.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TAGVERSION and DLNA_PROFILE as the LMS 8.3 scanner gets them from Audio::Scan 1.02 (id3.c, mp3.c, wav.c, aac.c,
 * mp4.c, asf.c; Slim::Formats::FLAC "FLAC, " + id3_version)
 */
class TagVersionAndDlnaProfileTest {

    @TempDir
    Path dir;

    /** An ID3v1 tag; with a track number (byte 126) it is ID3v1.1 */
    private static byte[] v1(boolean trackNumber) {
        byte[] tag = new byte[128];
        tag[0] = 'T';
        tag[1] = 'A';
        tag[2] = 'G';
        tag[3] = 'X';
        if (trackNumber) tag[97 + 29] = 5;
        tag[127] = (byte) 255;
        return tag;
    }

    private Map<String, Object> id3(byte[] v2Head, byte[] v1) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (v2Head != null) out.write(v2Head);
        out.write(new byte[300]);
        if (v1 != null) out.write(v1);
        Path file = dir.resolve("t" + System.nanoTime() + ".mp3");
        Files.write(file, out.toByteArray());
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            return Id3Tags.read(in, in.length(), false);
        }
    }

    @Test
    void id3VersionsAsAudioScanWritesThem_v2First() throws IOException {
        byte[] v23 = {'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0};
        byte[] v24 = {'I', 'D', '3', 4, 0, 0, 0, 0, 0, 0};
        assertThat(Id3Tags.version(id3(v23, v1(true)))).contains("ID3v2.3.0, ID3v1.1");
        assertThat(Id3Tags.version(id3(v23, v1(false)))).contains("ID3v2.3.0, ID3v1");
        assertThat(Id3Tags.version(id3(v24, null))).contains("ID3v2.4.0");
        assertThat(Id3Tags.version(id3(null, v1(false)))).contains("ID3v1");
        assertThat(Id3Tags.version(id3(null, null))).isEmpty();
    }

    @Test
    void theVersionIsNoTag() throws IOException {
        TrackTags.Builder builder = new TrackTags.Builder();
        Id3Tags.addTo(id3(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0}, v1(true)), builder);
        assertThat(builder.build().values()).doesNotContainKey("id3_version");
    }

    @Test
    void mp3AndMp3x() {
        int mpeg1 = 3, mpeg2 = 2, mpeg25 = 0, layer3 = 1, layer2 = 2;
        assertThat(Mp3Format.dlnaProfile(mpeg1, layer3, 44100, 128)).isEqualTo("MP3");
        assertThat(Mp3Format.dlnaProfile(mpeg1, layer3, 48000, 320)).isEqualTo("MP3");
        assertThat(Mp3Format.dlnaProfile(mpeg1, layer3, 44100, 31)).isNull();
        assertThat(Mp3Format.dlnaProfile(mpeg2, layer3, 22050, 64)).isEqualTo("MP3X");
        assertThat(Mp3Format.dlnaProfile(mpeg2, layer3, 22050, 8)).isEqualTo("MP3X");
        assertThat(Mp3Format.dlnaProfile(mpeg25, layer3, 11025, 32)).isNull();
        assertThat(Mp3Format.dlnaProfile(mpeg1, layer2, 44100, 192)).isNull();
    }

    @Test
    void anMp3FileGetsItsProfile() throws IOException {
        // MPEG-1 layer III, 128 kbps, 44.1 kHz frames after an ID3v2.3 tag
        byte[] header = {(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0});
        for (int f = 0; f < 100; f++) {
            byte[] frame = new byte[417];
            System.arraycopy(header, 0, frame, 0, 4);
            out.write(frame);
        }
        Path file = dir.resolve("a.mp3");
        Files.write(file, out.toByteArray());
        assertThat(Mp3Format.parse(file).dlnaProfile()).isEqualTo("MP3");
    }

    @Test
    void lpcmForSixteenBitsUpToTwoChannels() {
        assertThat(WavFormat.dlnaProfile(2, 16, 44100)).isEqualTo("LPCM");
        assertThat(WavFormat.dlnaProfile(1, 16, 48000)).isEqualTo("LPCM");
        assertThat(WavFormat.dlnaProfile(2, 16, 32000)).isEqualTo("LPCM_low");
        assertThat(WavFormat.dlnaProfile(2, 16, 8000)).isEqualTo("LPCM_low");
        assertThat(WavFormat.dlnaProfile(2, 16, 96000)).isNull();
        assertThat(WavFormat.dlnaProfile(2, 24, 44100)).isNull();
        assertThat(WavFormat.dlnaProfile(6, 16, 44100)).isNull();
    }

    @Test
    void aacAdtsOnlyForLc() {
        assertThat(AacFormat.dlnaProfile(1, 44100, 2, 128)).isEqualTo("AAC_ADTS_192");
        assertThat(AacFormat.dlnaProfile(1, 44100, 2, 256)).isEqualTo("AAC_ADTS_320");
        assertThat(AacFormat.dlnaProfile(1, 44100, 2, 400)).isEqualTo("AAC_ADTS");
        assertThat(AacFormat.dlnaProfile(1, 22050, 2, 64)).isEqualTo("HEAAC_L2_ADTS_320");
        assertThat(AacFormat.dlnaProfile(1, 48000, 6, 384)).isEqualTo("AAC_MULT5_ADTS");
        assertThat(AacFormat.dlnaProfile(0, 44100, 2, 128)).isNull();
        assertThat(AacFormat.dlnaProfile(1, 44100, 8, 128)).isNull();
    }

    @Test
    void mp4ByObjectType() {
        assertThat(Mp4Format.dlnaProfile(false, 2, 44100, 2, 128000)).isEqualTo("AAC_ISO_192");
        assertThat(Mp4Format.dlnaProfile(false, 2, 44100, 2, 256000)).isEqualTo("AAC_ISO_320");
        assertThat(Mp4Format.dlnaProfile(false, 2, 48000, 6, 640000)).isEqualTo("AAC_MULT5_ISO");
        assertThat(Mp4Format.dlnaProfile(false, 5, 22050, 2, 48000)).isEqualTo("HEAAC_L2_ISO_128");
        assertThat(Mp4Format.dlnaProfile(false, 5, 44100, 2, 128000)).isEqualTo("HEAAC_L3_ISO");
        assertThat(Mp4Format.dlnaProfile(false, 29, 24000, 2, 32000)).isEqualTo("HEAACv2_L2_128");
        // the audio before moov, ALAC (no object type), a missing bitrate: none
        assertThat(Mp4Format.dlnaProfile(true, 2, 44100, 2, 128000)).isNull();
        assertThat(Mp4Format.dlnaProfile(false, 0, 44100, 2, 900000)).isNull();
        assertThat(Mp4Format.dlnaProfile(false, 2, 44100, 2, 0)).isNull();
    }

    @Test
    void wmaNarrowedByChannelsSamplerateAndBitrate() {
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x0161, 2, 44100, 128000))).isEqualTo("WMABASE");
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x0161, 2, 44100, 320000))).isEqualTo("WMAFULL");
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x0161, 2, 44100, 400000))).isNull();
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x0162, 6, 96000, 768000))).isEqualTo("WMAPRO");
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x0163, 2, 44100, 1000000))).isEqualTo("WMALSL");
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x0163, 6, 44100, 1000000))).isEqualTo("WMALSL_MULT5");
        assertThat(WmaFormat.profile(WmaFormat.validProfiles(0, 0x000a, 2, 44100, 128000))).isNull();
    }
}
