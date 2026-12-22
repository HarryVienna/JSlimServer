package net.haraldkreuzer.jslimserver.web.controller;

import net.haraldkreuzer.jslimserver.core.streaming.*;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteStream;
import net.haraldkreuzer.jslimserver.web.HttpBoundaryConfig;
import net.haraldkreuzer.jslimserver.core.format.AudioFormats;
import net.haraldkreuzer.jslimserver.core.format.StreamRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;

@Controller
public class StreamController {

    private static final Logger LOGGER = LoggerFactory.getLogger(StreamController.class);
    private static final int CHUNK_SIZE = 32768;
    /** Small blocks for a live stream: the player gets the data as it arrives */
    private static final int REMOTE_CHUNK_SIZE = 4096;

    private final CurrentStreams currentStreams;
    private final Scheduler blockingScheduler;
    private final PlayerMailboxes mailboxes;
    private final Players players;

    public StreamController(CurrentStreams currentStreams, Scheduler blockingScheduler, PlayerMailboxes mailboxes,
                            Players players) {
        this.currentStreams = currentStreams;
        this.blockingScheduler = blockingScheduler;
        this.mailboxes = mailboxes;
        this.players = players;
    }

    /**
     * Perl: localEndOfStream() — notifies the player's playback that all
     * local file bytes have been sent. The player continues playing from its buffer.
     * Posted into the player's mailbox (called on a Netty thread, which must not block). The stream stays open as
     * long as the player reads, so a newer track may have started meanwhile; its end of stream is not this one's
     * (identity: each start sets a new target, also in the mailbox).
     */
    private void notifyLocalEndOfStream(PlayerId playerId, StreamSource target) {
        mailboxes.of(playerId).post(() -> {
            if (currentStreams.get(playerId) != target) {
                LOGGER.debug("Stream of a replaced track complete, no LocalEndOfStream → {}", playerId);
            } else {
                players.of(playerId).flatMap(Player::playback).ifPresent(playback -> {
                    LOGGER.debug("LocalEndOfStream → {}", playerId);
                    playback.engine().localEndOfStream();
                });
            }
        });
    }

    private static Mono<Void> notFound(ServerHttpResponse response) {
        response.setStatusCode(HttpStatus.NOT_FOUND);
        return response.setComplete();
    }

    private static String contentType(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        if (name.endsWith(".flac")) return "audio/flac";
        if (name.endsWith(".ogg") || name.endsWith(".oga")) return "audio/ogg";
        if (name.endsWith(".m4a")) return "audio/mp4";
        if (name.endsWith(".aac")) return "audio/aac";
        if (name.endsWith(".wma")) return "audio/x-ms-wma";
        if (name.endsWith(".wav")) return "audio/wav";
        if (name.endsWith(".aiff") || name.endsWith(".aif")) return "audio/aiff";
        return "audio/mpeg";
    }

    @GetMapping("/stream")
    public Mono<Void> streamAudio(
            @RequestParam(value = "player", required = false) String playerId,
            ServerHttpResponse response) {
        // The start blocks (file size, a cue sheet or a header parsed): off the event loop, like every synchronous
        // controller (HttpBoundaryConfig.blockingControllers)
        LOGGER.info("Stream request from player: {}", playerId);
        // the boundary where the player's id comes in: the player asks with its own (strm); without one, or with
        // anything else, there is nothing to serve
        if (!PlayerId.isValid(playerId)) {
            LOGGER.error("No stream target for player: {}", playerId);
            return notFound(response);
        }
        PlayerId player = PlayerId.of(playerId);
        return Mono.defer(() -> stream(player, response)).subscribeOn(blockingScheduler);
    }

    private Mono<Void> stream(PlayerId playerId, ServerHttpResponse response) {
        StreamSource source = currentStreams.get(playerId);
        if (source instanceof RemoteStreamTarget remote) {
            RemoteStream stream = remote.stream();
            return streamLive(playerId, remote, stream, stream::audio, stream.contentType(), "remote " + stream.url(),
                    response);
        }
        if (source instanceof TranscodedStreamTarget converted) {
            return streamLive(playerId, converted, converted.stream(), converted.stream()::audio,
                    contentTypeOfFormat(converted.format()), "converted to " + converted.format(), response);
        }
        StreamTarget target = source instanceof StreamTarget file ? file : null;
        if (target == null || !Files.exists(target.audioFile())) {
            LOGGER.error("No stream target or file not found for player: {}", playerId);
            return notFound(response);
        }

        Path audioFile = target.audioFile();
        long fileSize;
        try {
            fileSize = Files.size(audioFile);
        } catch (IOException e) {
            LOGGER.error("Failed to get file size", e);
            return notFound(response);
        }

        // A slice of the file for a CUE track or a seek position; the format knows where a time is (core.format)
        // Perl: restartOffset — after the player lost its connection the file goes on at the bytes it has
        StreamRange range = target.isCueTrack()
                ? AudioFormats.streamRange(audioFile, target.startMs(), target.endMs())
                : target.restartOffset() > 0 ? new StreamRange(0, 0, target.restartOffset(), -1)
                : StreamRange.whole();
        if (target.stripHeader()) range = AudioFormats.withoutHeader(audioFile, range);
        long headerLen      = range.hasHeader() ? range.headerEnd() - range.headerStart() : 0;
        long audioSegmentLen = (range.end() >= 0) ? range.end() - range.start() : fileSize - range.start();
        long streamLength    = headerLen + audioSegmentLen;

        if (target.isCueTrack() || target.stripHeader()) {
            LOGGER.info("Streaming part of {}: bytes {}-{} [{}-{}ms] header={}",
                    audioFile.getFileName(), range.start(), range.end() < 0 ? "EOF" : range.end(),
                    target.startMs(), target.endMs(), headerLen);
        } else {
            LOGGER.info("Streaming file: {} ({} bytes)", audioFile.getFileName(), fileSize);
        }

        // Read on demand only: the file is read as fast as the player takes the data (back pressure), the
        // blocking reads run on a virtual thread. From the middle of a file the format's header goes first.
        DataBufferFactory bufferFactory = response.bufferFactory();
        Flux<DataBuffer> body = Flux.concat(
                        range.hasHeader() ? read(audioFile, range.headerStart(), headerLen, bufferFactory) : Flux.empty(),
                        read(audioFile, range.start(), audioSegmentLen, bufferFactory))
                .subscribeOn(blockingScheduler);

        response.setStatusCode(HttpStatus.OK);
        response.getHeaders().setContentType(MediaType.parseMediaType(contentType(audioFile)));
        response.getHeaders().set(HttpHeaders.CONNECTION, "close");
        response.getHeaders().setContentLength(streamLength);
        // writeWith completes once the last byte has been written to the connection.
        return response.writeWith(body)
                .doOnSuccess(v -> {
                    LOGGER.info("Stream complete. Total bytes sent: {}", streamLength);
                    // Perl: localEndOfStream() — all bytes sent; player still draining buffer.
                    notifyLocalEndOfStream(playerId, target);
                })
                .doOnError(e -> LOGGER.warn("Stream interrupted (player disconnected?): {}", e.getMessage()))
                .doOnCancel(() -> LOGGER.info("Stream cancelled (player closed the connection): {}", playerId));
    }

    /**
     * A stream without a known length — a remote stream (proxy, Perl: streamMode I) or a conversion — as fast as the
     * player takes the data. Its end is the local end of stream (Perl: localEndOfStream); for a radio station the
     * playback engine then decides whether to stream it again.
     */
    private Mono<Void> streamLive(PlayerId playerId, StreamSource target, Closeable closeable,
                                  Callable<InputStream> audio, String contentType, String what,
                                  ServerHttpResponse response) {
        LOGGER.info("Streaming {} to {}", what, playerId);

        AtomicLong sent = new AtomicLong();
        Flux<DataBuffer> body = DataBufferUtils.readInputStream(audio, response.bufferFactory(), REMOTE_CHUNK_SIZE)
                .doOnNext(buffer -> {
                    long before = sent.getAndAdd(buffer.readableByteCount());
                    if (before == 0 || before / 1_000_000 != sent.get() / 1_000_000) {
                        LOGGER.debug("{}: {} bytes sent ({})", playerId, sent.get(), what);
                    }
                })
                .subscribeOn(blockingScheduler);

        response.setStatusCode(HttpStatus.OK);
        if (contentType != null) {
            try {
                response.getHeaders().setContentType(MediaType.parseMediaType(contentType));
            } catch (IllegalArgumentException e) {
                LOGGER.debug("Content type {} not usable: {}", contentType, e.getMessage());
            }
        }
        response.getHeaders().set(HttpHeaders.CONNECTION, "close");
        // HTTP/1.0 without chunking, the body up to the end of the connection (HttpBoundaryConfig)
        response.getHeaders().set(HttpBoundaryConfig.RAW_BODY, "1");
        return response.writeWith(body)
                .doOnSuccess(v -> {
                    LOGGER.info("Stream ended: {}", what);
                    notifyLocalEndOfStream(playerId, target);
                })
                .doOnError(e -> {
                    LOGGER.warn("Stream interrupted ({}): {}", what, e.getMessage());
                    closeQuietly(closeable);
                })
                .doOnCancel(() -> {
                    LOGGER.info("Stream cancelled (player closed the connection): {}", playerId);
                    closeQuietly(closeable);
                });
    }

    private static void closeQuietly(Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException e) {
            LOGGER.debug("closing interrupted stream: {}", e.getMessage());
        }
    }

    private static String contentTypeOfFormat(String format) {
        return switch (format) {
            case "flc" -> "audio/flac";
            case "mp3" -> "audio/mpeg";
            default -> "application/octet-stream";
        };
    }

    /** {@code length} bytes of {@code file} from {@code position}, read chunk by chunk on demand. */
    private static Flux<DataBuffer> read(Path file, long position, long length, DataBufferFactory bufferFactory) {
        Flux<DataBuffer> chunks = DataBufferUtils.readByteChannel(() -> {
            SeekableByteChannel ch = Files.newByteChannel(file);
            ch.position(position);
            return ch;
        }, bufferFactory, CHUNK_SIZE);
        return DataBufferUtils.takeUntilByteCount(chunks, length);
    }
}