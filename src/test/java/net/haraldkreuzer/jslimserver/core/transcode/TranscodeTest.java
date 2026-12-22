package net.haraldkreuzer.jslimserver.core.transcode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static net.haraldkreuzer.jslimserver.core.transcode.Capability.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The choice of Perl's getConvertCommand2 over the convert.conf table, and ffmpeg doing it. */
class TranscodeTest {

    private static final List<String> SQUEEZEBOX2 = List.of("wma", "ogg", "flc", "aif", "pcm", "mp3");
    private static final List<String> SOFTSQUEEZE = List.of("flc", "aif", "pcm", "mp3");
    /** Squeezebox Radio, from its HELO capabilities */
    private static final List<String> RADIO = List.of("alc", "aac", "ogg", "ops", "wma", "wmap", "wmal", "flc", "pcm", "mp3");

    private final TranscodeTable table = TranscodeTable.standard();

    private Transcoding choose(String type, List<String> formats, Set<Capability> modes, Set<Capability> need,
                               Set<Capability> want) {
        return table.choose(type, formats, modes, need, want, false).orElseThrow();
    }

    @Test
    void aacRadioForAnOldPlayerBecomesFlacLikeTheLms() {
        // the capture: SoftSqueeze, SWR3 AAC → "Matched: aac->flc via: [faad] … | [flac] …"
        Transcoding t = choose("aac", SOFTSQUEEZE, EnumSet.of(STDIN), Set.of(), Set.of());
        assertThat(t.streamFormat()).isEqualTo("flc");
        assertThat(t.isPassthrough()).isFalse();
        assertThat(t.streamMode()).isEqualTo(STDIN);
    }

    @Test
    void aacForTheRadioGoesThrough() {
        Transcoding t = choose("aac", RADIO, EnumSet.of(STDIN), Set.of(), Set.of());
        assertThat(t.streamFormat()).isEqualTo("aac");
        assertThat(t.isPassthrough()).isTrue();
    }

    @Test
    void theOrderOfThePlayerFormatsDecides() {
        // Squeezebox2 lists ogg before flc: a Vorbis file goes through, an ALAC file becomes FLAC
        assertThat(choose("ogg", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), Set.of()).isPassthrough()).isTrue();
        assertThat(choose("alc", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), Set.of()).streamFormat()).isEqualTo("flc");
    }

    @Test
    void aBitrateLimitMakesAnMp3() {
        // Perl: _rateLimit → want B; the passthrough lacks it and only stays in reserve
        Transcoding t = choose("flc", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), EnumSet.of(BITRATE));
        assertThat(t.streamFormat()).isEqualTo("mp3");
        assertThat(t.used()).contains(BITRATE);

        Transcoding mp3 = choose("mp3", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), EnumSet.of(BITRATE));
        assertThat(mp3.rule().forceProfile()).isTrue();   // "mp3 mp3 transcode *"
    }

    @Test
    void theBitrateOfWhatComesOut() {
        FfmpegCommand.Options limited = new FfmpegCommand.Options(Path.of("a.flac"), "flc", 0, null, 192, null, 24);
        FfmpegCommand.Options plain = FfmpegCommand.Options.file(Path.of("a.flac"));

        Transcoding mp3 = choose("flc", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), EnumSet.of(BITRATE));
        assertThat(FfmpegCommand.bitrate(mp3, limited, 44_100)).isEqualTo(192_000);
        assertThat(FfmpegCommand.bitrate(choose("wma", List.of("mp3"), EnumSet.of(FILE), Set.of(), Set.of()), plain, null))
                .isEqualTo(320_000);
        // Perl: guessBitrateFromFormat — half of a CD
        assertThat(FfmpegCommand.bitrate(choose("alc", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), Set.of()), plain, 96_000))
                .isEqualTo(705_600);
        Transcoding pcm = choose("wma", List.of("pcm"), EnumSet.of(FILE), Set.of(), Set.of());
        assertThat(FfmpegCommand.bitrate(pcm, plain, 48_000)).isEqualTo(1_536_000);
        assertThat(FfmpegCommand.bitrate(pcm, plain, null)).isEqualTo(1_411_200);
    }

    @Test
    void aTooHighSampleRateIsResampled() {
        Transcoding t = choose("flc", SQUEEZEBOX2, EnumSet.of(FILE), EnumSet.of(RESAMPLE), Set.of());
        assertThat(t.isPassthrough()).isFalse();
        assertThat(t.streamFormat()).isEqualTo("flc");
    }

    @Test
    void seekingInAFormatTheServerCannotSeekConverts() {
        Transcoding t = choose("ogg", SQUEEZEBOX2, EnumSet.of(FILE), EnumSet.of(START), Set.of());
        assertThat(t.streamFormat()).isEqualTo("flc");
        assertThat(table.choose("flc", SQUEEZEBOX2, EnumSet.of(FILE), EnumSet.of(START), Set.of(), true)
                .orElseThrow().isPassthrough()).isTrue();
    }

    @Test
    void prioritizeNativeMovesTheSourceFormatFirstLikeTheLmsDefault() {
        // WAV for a Squeezebox2: pcm first, so it goes through instead of becoming FLAC
        assertThat(TranscodeTable.prioritizeNative("wav", SQUEEZEBOX2)).startsWith("pcm");
        assertThat(table.choose("wav", TranscodeTable.prioritizeNative("wav", SQUEEZEBOX2), EnumSet.of(FILE),
                Set.of(), Set.of(), false).orElseThrow().isPassthrough()).isTrue();
        // Perl's grep drops the other formats containing the type
        assertThat(TranscodeTable.prioritizeNative("wma", RADIO)).containsExactly("wma", "alc", "aac", "ogg", "ops", "flc", "pcm", "mp3");
        assertThat(TranscodeTable.prioritizeNative("alc", SQUEEZEBOX2)).isEqualTo(SQUEEZEBOX2);
    }

    @Test
    void aTooDeepTrackForThePlayerIsConvertedTo16Bit() {
        Transcoding t = choose("flc", SOFTSQUEEZE, EnumSet.of(FILE), EnumSet.of(BIT_DEPTH), Set.of());
        assertThat(t.isPassthrough()).isFalse();
        assertThat(FfmpegCommand.arguments(t, new FfmpegCommand.Options(Path.of("hires.flac"), "flc", 0, null, 0, null, 16)))
                .containsSubsequence("-c:a", "flac", "-sample_fmt", "s16");
        // a player that takes 24 bit keeps the depth of the source
        assertThat(FfmpegCommand.arguments(t, new FfmpegCommand.Options(Path.of("hires.flac"), "flc", 0, null, 0, 96000, 24)))
                .doesNotContain("-sample_fmt");
    }

    @Test
    void dsdGoesThroughToAPlayerThatDecodesIt_elseFfmpegMakesFlac() {
        List<String> squeezelite = List.of("dsf", "dff", "alc", "flc", "pcm", "mp3");
        assertThat(choose("dsf", squeezelite, EnumSet.of(FILE), Set.of(), Set.of()).isPassthrough()).isTrue();
        assertThat(choose("dff", squeezelite, EnumSet.of(FILE), Set.of(), Set.of()).isPassthrough()).isTrue();

        Transcoding t = choose("dsf", SQUEEZEBOX2, EnumSet.of(FILE), EnumSet.of(RESAMPLE), Set.of());
        assertThat(t.isPassthrough()).isFalse();
        assertThat(t.streamFormat()).isEqualTo("flc");
        assertThat(choose("dff", SOFTSQUEEZE, EnumSet.of(FILE), EnumSet.of(RESAMPLE), Set.of()).streamFormat())
                .isEqualTo("flc");
        // seeking in DSD: the server cannot, ffmpeg can
        assertThat(choose("dsf", squeezelite, EnumSet.of(FILE), EnumSet.of(START), Set.of()).isPassthrough()).isFalse();
    }

    @Test
    void nothingMatchesAnUnknownType() {
        assertThat(table.choose("xyz", SQUEEZEBOX2, EnumSet.of(FILE), Set.of(), Set.of(), false)).isEmpty();
    }

    @Test
    void ffmpegArgumentsForAStreamOnStdin() {
        Transcoding t = choose("aac", SOFTSQUEEZE, EnumSet.of(STDIN), Set.of(), Set.of());
        assertThat(FfmpegCommand.arguments(t, FfmpegCommand.Options.stdin("aac")))
                .containsSubsequence("-f", "aac", "-i", "pipe:0", "-map", "0:a:0", "-c:a", "flac", "-compression_level", "0",
                        "-f", "flac", "pipe:1");
    }

    @Test
    void ffmpegArgumentsForASeekWithABitrateLimit() {
        Transcoding t = choose("flc", SQUEEZEBOX2, EnumSet.of(FILE), EnumSet.of(START, END), EnumSet.of(BITRATE));
        List<String> args = FfmpegCommand.arguments(t,
                new FfmpegCommand.Options(Path.of("a.flac"), "flc", 30, 90.0, 192, null, 24));
        assertThat(args).containsSubsequence("-ss", "30.000", "-i", "a.flac", "-t", "60.000", "-c:a", "libmp3lame",
                "-b:a", "192k");
    }

    /** With the ffmpeg of bin/: a generated AAC file, converted to FLAC like for the SoftSqueeze */
    @Test
    void ffmpegConvertsAacToFlac(@TempDir Path dir) throws Exception {
        Ffmpeg ffmpeg = new Ffmpeg("");
        assumeTrue(ffmpeg.isAvailable(), "ffmpeg not installed (bin/README.md)");

        Path aac = dir.resolve("tone.aac");
        Process make = new ProcessBuilder(ffmpeg.executable(), "-hide_banner", "-loglevel", "error", "-f", "lavfi",
                "-i", "sine=frequency=440:duration=2", "-c:a", "aac", "-f", "adts", aac.toString())
                .redirectErrorStream(true).start();
        make.getInputStream().readAllBytes();
        assertThat(make.waitFor()).isZero();

        Transcoding t = choose("aac", SOFTSQUEEZE, EnumSet.of(STDIN), Set.of(), Set.of());
        try (InputStream in = Files.newInputStream(aac);
             TranscodedStream flac = ffmpeg.start(FfmpegCommand.arguments(t, FfmpegCommand.Options.stdin("aac")), in)) {
            byte[] out = flac.audio().readAllBytes();
            assertThat(new String(out, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("fLaC");
            assertThat(out.length).isGreaterThan(10_000);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void rawPcmStreamsConvertToFlacOrMp3WithExplicitInputFormat() {
        Transcoding flac = choose("s16le", RADIO, EnumSet.of(STDIN), Set.of(), Set.of());
        assertThat(flac.streamFormat()).isEqualTo("flc");
        assertThat(flac.isPassthrough()).isFalse();

        List<String> s16Args = FfmpegCommand.arguments(flac, FfmpegCommand.Options.stdin("s16le"));
        assertThat(s16Args).containsSubsequence("-probesize", "32768", "-analyzeduration", "0",
                "-f", "s16le", "-ar", "44100", "-ac", "2", "-i", "pipe:0",
                "-c:a", "flac", "-compression_level", "0", "-f", "flac", "-flush_packets", "1", "pipe:1");

        Transcoding s24Flac = choose("s24le", SOFTSQUEEZE, EnumSet.of(STDIN), Set.of(), Set.of());
        List<String> s24Args = FfmpegCommand.arguments(s24Flac,
                new FfmpegCommand.Options(null, "s24le", 0, null, 0, null, 16, 48_000, 2));
        assertThat(s24Args).containsSubsequence("-f", "s24le", "-ar", "48000", "-ac", "2", "-i", "pipe:0",
                "-c:a", "flac", "-sample_fmt", "s16");

        Transcoding mp3Only = choose("s16le", List.of("mp3"), EnumSet.of(STDIN), Set.of(), Set.of());
        assertThat(mp3Only.streamFormat()).isEqualTo("mp3");
    }

    @Test
    void ffmpegConvertsRawS16LePcmToFlac() throws Exception {
        Ffmpeg ffmpeg = new Ffmpeg("");
        assumeTrue(ffmpeg.isAvailable(), "ffmpeg not installed (bin/README.md)");

        // 0.25 s of 440 Hz stereo sine wave as raw s16le (44100 Hz)
        int frames = 11_025;
        byte[] pcm = new byte[frames * 4];
        for (int i = 0; i < frames; i++) {
            short sample = (short) (Math.sin(2 * Math.PI * 440 * i / 44_100.0) * 16_000);
            int off = i * 4;
            pcm[off] = (byte) (sample & 0xFF);
            pcm[off + 1] = (byte) ((sample >> 8) & 0xFF);
            pcm[off + 2] = pcm[off];
            pcm[off + 3] = pcm[off + 1];
        }

        Transcoding t = choose("s16le", RADIO, EnumSet.of(STDIN), Set.of(), Set.of());
        try (InputStream in = new java.io.ByteArrayInputStream(pcm);
             TranscodedStream flac = ffmpeg.start(FfmpegCommand.arguments(t, FfmpegCommand.Options.stdin("s16le")), in)) {
            byte[] out = flac.audio().readAllBytes();
            assertThat(new String(out, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("fLaC");
            assertThat(out.length).isGreaterThan(5_000);
        }
    }

    @Test
    void closingATranscodedStreamDoesNotBlockWhenInputCloseBlocks() throws Exception {
        AtomicInteger destroyCalls = new AtomicInteger();
        Process fakeProcess = new Process() {
            @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public int waitFor() { return 0; }
            @Override public int exitValue() { return 0; }
            @Override public void destroy() { destroyCalls.incrementAndGet(); }
            @Override public Process destroyForcibly() { destroyCalls.incrementAndGet(); return this; }
        };
        CountDownLatch inputCloseStarted = new CountDownLatch(1);
        CountDownLatch allowInputClose = new CountDownLatch(1);
        Closeable slowInput = () -> {
            inputCloseStarted.countDown();
            try {
                allowInputClose.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        TranscodedStream stream = new TranscodedStream(fakeProcess, slowInput);
        long startNanos = System.nanoTime();
        stream.close();
        stream.close(); // idempotent
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMs).isLessThan(500);
        assertThat(destroyCalls.get()).isEqualTo(1);
        assertThat(inputCloseStarted.await(2, TimeUnit.SECONDS)).isTrue();
        allowInputClose.countDown();
    }

    @Test
    void closingWedgedFfmpegWithUnreadStdoutDoesNotHang() throws Exception {
        Ffmpeg ffmpeg = new Ffmpeg("");
        assumeTrue(ffmpeg.isAvailable(), "ffmpeg not installed (bin/README.md)");

        CountDownLatch inputClosed = new CountDownLatch(1);
        InputStream endlessPcm = new InputStream() {
            private volatile boolean closed;

            @Override
            public int read() {
                return closed ? -1 : 0;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (closed) return -1;
                return Math.min(len, 4096);
            }

            @Override
            public void close() {
                closed = true;
                inputClosed.countDown();
            }
        };

        Transcoding t = choose("s16le", RADIO, EnumSet.of(STDIN), Set.of(), Set.of());
        TranscodedStream flac = ffmpeg.start(FfmpegCommand.arguments(t, FfmpegCommand.Options.stdin("s16le")), endlessPcm);
        // Never read flac.audio() so stdout and stdin pipe buffers fill up — simulating an unplugged player
        Thread.sleep(250);

        long startNanos = System.nanoTime();
        flac.close();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMs).isLessThan(1_000);
        assertThat(inputClosed.await(3, TimeUnit.SECONDS)).isTrue();
    }
}
