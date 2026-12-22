package net.haraldkreuzer.jslimserver.core.playback;

import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.format.AudioFormats;
import net.haraldkreuzer.jslimserver.core.format.ContentTypes;
import net.haraldkreuzer.jslimserver.core.format.WavFormat;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.queue.PlayQueue;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.streaming.*;
import net.haraldkreuzer.jslimserver.core.transcode.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The songs of a player's play queue and their sources (Perl: Slim::Player::Song new, getNextSong and open with
 * TranscodingHelper::getConvertCommand2): a local file is served by /stream as it is (seeking in FLAC/WAV/MP3
 * there) or converted by ffmpeg; a remote entry is resolved (redirects, playlist files) and read by the server for
 * the player (proxy, Perl streamMode I), converted on the way if the player does not decode it. What /stream serves
 * goes to {@link CurrentStreams}. Used only in the player's mailbox.
 */
public class QueueSongSource implements SongSource<Song> {

    private static final Logger LOGGER = LoggerFactory.getLogger(QueueSongSource.class);

    /** The table of the LMS convert.conf, every conversion done by ffmpeg */
    private static final TranscodeTable CONVERSIONS = TranscodeTable.standard();

    private final PlayerId playerId;
    private final PlayQueue queue;
    private final Function<QueueItem, Track> tracks;
    private final PlayerDevice<Song> device;
    private final PlaybackSettings settings;
    private final Consumer<PlayerEvent> events;
    private final PlayerMailbox mailbox;
    private final SourceResolver sourceResolver;
    private final ProtocolHandlers protocols;
    private final Ffmpeg ffmpeg;
    private final CurrentStreams currentStreams;
    private final RemoteTitles remoteTitles;

    /** A remote stream already opened off-mailbox during {@link #resolve}, waiting for {@link #open} */
    record PendingRemote(RemoteStream stream, StreamTitles titles) {
        void close() {
            try {
                stream.close();
            } catch (IOException ignored) {
                // closing an unused pre-opened stream
            }
            titles.end();
        }
    }

    /** The source /stream reads for the player now: a remote stream or a conversion (Perl: songStreamController) */
    private Closeable currentSource;
    /** The titles of the remote stream that is open now; they end with it */
    private StreamTitles currentTitles;

    QueueSongSource(PlayerId playerId, PlayQueue queue, Function<QueueItem, Track> tracks, PlayerDevice<Song> device,
                    PlaybackSettings settings, Consumer<PlayerEvent> events, PlayerMailbox mailbox,
                    SourceResolver sourceResolver, ProtocolHandlers protocols, Ffmpeg ffmpeg, CurrentStreams currentStreams,
                    RemoteTitles remoteTitles) {
        this.remoteTitles = remoteTitles;
        this.playerId = playerId;
        this.queue = queue;
        this.tracks = tracks;
        this.device = device;
        this.settings = settings;
        this.events = events;
        this.mailbox = mailbox;
        this.sourceResolver = sourceResolver;
        this.protocols = protocols;
        this.ffmpeg = ffmpeg;
        this.currentStreams = currentStreams;
    }

    @Override
    public int count() {
        return queue.count();
    }

    @Override
    public Song newSong(int index, SeekData seek) {
        QueueItem item = queue.item(index);
        if (item == null) {
            LOGGER.error("No track at playlist index {}", index);
            return null;
        }
        // a library track has its Track; a remote entry only its URL and what the source told about it
        Song song = Song.create(index, item, tracks.apply(item), seek, protocols);
        if (song.getHandler().isLocal() && !song.canSeek()) {
            Track track = song.getTrack();
            String type = track != null && track.getContent_type() != null ? track.getContent_type() : "mp3";
            boolean seekable = CONVERSIONS.choose(type, playerFormats(type), EnumSet.of(Capability.FILE),
                    EnumSet.of(Capability.START), Set.of(), false, ffmpeg.isAvailable()).isPresent();
            song.setTranscodeSeekable(seekable);
        }
        return song;
    }

    @Override
    public boolean isEntry(Song song, int index) {
        return song.getItem().equals(queue.item(index));
    }

    /**
     * Perl: $song->getNextSong — local files are ready at once; a remote entry is resolved and opened (including
     * the buffering of a looping sound) on a virtual thread off the player's mailbox, so network I/O never blocks the mailbox.
     */
    @Override
    public void resolve(Song song, Runnable onReady, Consumer<String> onError) {
        if (!song.isRemote()) {
            onReady.run();
            return;
        }
        String entryUrl = song.getItem().url();
        Thread.ofVirtual().name("resolve-" + playerId).start(() -> {
            StreamTitles titles = new StreamTitles(song);
            RemoteStream stream = null;
            try {
                Consumer<String> titleListener = title -> mailbox.post(() -> titles.received(title));
                Optional<RemoteStream> direct = song.getHandler().openStream(entryUrl, titleListener);
                stream = direct.isPresent()
                        ? direct.get()
                        : sourceResolver.open(song.getHandler().fetchUrl(entryUrl), titleListener);
                // Perl: $handler->shouldLoop (tone://) — buffer off the mailbox
                if (song.getHandler().shouldLoop()) stream = stream.looped();
                RemoteStream opened = stream;
                titles.stream = opened;
                PendingRemote pending = new PendingRemote(opened, titles);
                try {
                    mailbox.post(() -> {
                        discard(song);
                        song.setPendingRemote(pending);
                        onReady.run();
                        if (song.getPendingRemote() == pending && song.getStatus() == SongStatus.FINISHED) {
                            discard(song);
                        }
                    });
                } catch (RuntimeException rejected) {
                    pending.close();
                }
            } catch (SourceException e) {
                if (stream != null) closeQuietly(stream);
                titles.end();
                LOGGER.warn("{}: cannot resolve {}: {}", playerId, entryUrl, e.getMessage());
                mailbox.post(() -> onError.accept(e.token()));
            } catch (IOException e) {
                if (stream != null) closeQuietly(stream);
                titles.end();
                LOGGER.warn("{}: cannot open {}: {}", playerId, entryUrl, e.getMessage());
                mailbox.post(() -> onError.accept("PROBLEM_CONVERT_STREAM"));
            } catch (RuntimeException e) {
                if (stream != null) closeQuietly(stream);
                titles.end();
                LOGGER.warn("{}: cannot resolve {}", playerId, entryUrl, e);
                mailbox.post(() -> onError.accept("PROBLEM_OPENING"));
            }
        });
    }

    @Override
    public boolean needsResolving(Song song) {
        return song.isRemote() && song.getPendingRemote() == null;
    }

    /**
     * Perl: Song::getSeekDataByPosition with Protocols::File — a whole local file the player gets as it is goes on at
     * the bytes it has (complete if it has them all). Not for a conversion (Perl: _transcoded), a part of a file (a CUE
     * track, a start in the middle; TODO Perl: totalbytes and offset of the part) or a remote stream (TODO Perl:
     * Protocols::HTTP getSeekDataByPosition): those start again at the time played.
     */
    @Override
    public Optional<ResumePoint> resumePoint(Song song, long bytesReceived) {
        if (song.isRemote() || song.getConversion() != null || song.getStreamUrl() == null) return Optional.empty();
        Track track = song.getTrack();
        if (track == null || Boolean.TRUE.equals(track.getCueTrack()) || song.getStartOffsetSeconds() > 0) {
            return Optional.empty();
        }
        String url = song.getStreamUrl();
        int hashPos = url.lastIndexOf('#');
        try {
            Path file = FileProtocol.path(hashPos >= 0 ? url.substring(0, hashPos) : url);
            // Perl: restartOffset => $position + $song->offset — without the header the player's bytes start at the
            // samples
            long offset = 0;
            long length = Files.size(file);
            if (song.isStripHeader()) {
                Optional<WavFormat.Samples> samples = WavFormat.samples(file);
                if (samples.isPresent()) {
                    offset = samples.get().offset();
                    length = samples.get().size();
                }
            }
            if (bytesReceived >= length) return Optional.of(new ResumePoint.Complete());
            return Optional.of(new ResumePoint.At(new SeekData(0, offset + bytesReceived)));
        } catch (IOException e) {
            LOGGER.debug("{}: no size of {}: {}", playerId, url, e.getMessage());
            return Optional.empty();
        }
    }

    /** Perl: $song->open */
    @Override
    public OpenResult open(Song song, SeekData seek) {
        if (song.getStreamUrl() == null) return OpenResult.failed("PROBLEM_OPENING");
        song.setConversion(null);
        // Perl: _Stream — replay_gain => ReplayGain->fetchGainMode($client, $song)
        song.setReplayGain(ReplayGain.gain(settings.replayGainMode(), settings.remoteReplayGain(), song,
                index -> {
                    QueueItem item = queue.item(index);
                    return item != null ? tracks.apply(item) : null;
                }, queue.count(), settings.repeat()));
        return song.isRemote() ? openRemote(song) : openLocal(song, seek);
    }

    /** A local file: /stream ends by itself; a remote stream or a conversion is closed (Perl: songStreamController->close) */
    @Override
    public void close() {
        if (currentSource != null) {
            closeQuietly(currentSource);
            currentSource = null;
        }
        if (currentTitles != null) {
            currentTitles.end();
            currentTitles = null;
        }
    }

    @Override
    public void discard(Song song) {
        if (song == null) return;
        PendingRemote pending = song.getPendingRemote();
        if (pending != null) {
            song.setPendingRemote(null);
            pending.close();
        }
    }

    /**
     * Perl: Song::open for a remote entry — takes the stream already opened off-mailbox by {@link #resolve} and hands
     * it to /stream directly or through ffmpeg (no blocking I/O in the player's mailbox).
     */
    private OpenResult openRemote(Song song) {
        PendingRemote pending = song.getPendingRemote();
        if (pending == null) throw new IllegalStateException(playerId + ": " + song + " was not resolved");
        song.setPendingRemote(null);

        RemoteStream stream = pending.stream();
        StreamTitles titles = pending.titles();
        song.setRemoteStream(stream);
        currentTitles = titles;
        try {
            OpenResult result = startRemote(song, stream);
            titles.activate();
            return result;
        } catch (IOException | RuntimeException e) {
            // the stream is open, but nothing reads it: closed with its titles, no connection stays behind
            LOGGER.warn("{}: cannot convert {}: {}", playerId, song.getStreamUrl(), e.getMessage());
            closeQuietly(stream);
            titles.end();
            currentTitles = null;
            return OpenResult.failed("PROBLEM_CONVERT_STREAM");
        }
    }

    /**
     * Perl: getConvertCommand2 with streamMode I — the open stream goes to the player as it is, or ffmpeg converts it
     * on the way; an IOException when there is no conversion or ffmpeg does not start
     */
    private OpenResult startRemote(Song song, RemoteStream stream) throws IOException {
        int bitrate = stream.bitrateKbps() * 1000;
        remoteTitles.streamOpened(song.getItem().url(), stream.stationName(), stream.format(), bitrate);
        song.setRemoteBitrate(bitrate);

        String type = stream.format();
        Set<Capability> want = rateLimit(type, bitrate) > 0 ? EnumSet.of(Capability.BITRATE) : Set.of();
        Optional<Transcoding> transcoding = CONVERSIONS.choose(type, playerFormats(type), EnumSet.of(Capability.STDIN),
                Set.of(), want, false, ffmpeg.isAvailable());
        if (transcoding.isEmpty()) throw new IOException("no conversion for " + type);
        if (transcoding.get().isPassthrough()) {
            currentSource = stream;
            currentStreams.set(playerId, new RemoteStreamTarget(stream));
        } else {
            FfmpegCommand.Options options = new FfmpegCommand.Options(null, type, 0, null,
                    rateLimit(type, bitrate), null, device.profile().maxSampleSize(),
                    stream.inputSampleRate(), stream.inputChannels());
            TranscodedStream converted = ffmpeg.start(FfmpegCommand.arguments(transcoding.get(), options), stream.audio());
            currentSource = converted;
            currentStreams.set(playerId, new TranscodedStreamTarget(converted, transcoding.get().streamFormat()));
            StreamFormat format = convertedFormat(transcoding.get().streamFormat(), stream.inputSampleRate());
            int convertedBitrate = FfmpegCommand.bitrate(transcoding.get(), options, stream.inputSampleRate());
            if (stream.isRawPcm()) {
                format = format.forLiveRawPcm(type);
            } else if (ContentTypes.MP3.equals(format.contentType())) {
                // Perl: Squeezebox::play — a live stream buffers bufferSecs of its bitrate, here the MP3 bitrate
                format = StreamFormat.remote(ContentTypes.MP3, convertedBitrate / 1000, settings.bufferSecs());
            }
            song.setConversion(new Song.Conversion(format, convertedBitrate));
        }
        return OpenResult.opened(stream.url());
    }

    private void closeQuietly(Closeable source) {
        try {
            source.close();
        } catch (IOException e) {
            LOGGER.debug("{}: closing the source: {}", playerId, e.getMessage());
        }
    }

    /**
     * Perl: Song::open for a local file — getConvertCommand2 with streamMode F: the player decodes the file (served
     * by /stream, seeking in FLAC/WAV/MP3 there), or ffmpeg converts it (other formats, seeking in them, too high
     * sample rate, bitrate limit).
     */
    private OpenResult openLocal(Song song, SeekData seek) {
        StreamTarget target = buildTarget(song, seek);
        song.setStripHeader(false);
        Track track = song.getTrack();
        String type = track != null && track.getContent_type() != null ? track.getContent_type() : "mp3";

        EnumSet<Capability> need = EnumSet.noneOf(Capability.class);
        if (target.startMs() != null && target.startMs() > 0) need.add(Capability.START);
        if (target.endMs() != null) need.add(Capability.END);
        Integer sampleRate = samplerateLimit(track);
        if (sampleRate != null) need.add(Capability.RESAMPLE);
        int maxSampleSize = device.profile().maxSampleSize();
        if (track != null && track.getSamplesize() != null && track.getSamplesize() > maxSampleSize) {
            need.add(Capability.BIT_DEPTH);
        }
        int rateLimit = rateLimit(type, track != null && track.getBitrate() != null ? track.getBitrate().intValue() : 0);
        Set<Capability> want = rateLimit > 0 ? EnumSet.of(Capability.BITRATE) : Set.of();

        Optional<Transcoding> transcoding = CONVERSIONS.choose(type, playerFormats(type), EnumSet.of(Capability.FILE),
                need, want, AudioFormats.canSeek(song.getStreamUrl()), ffmpeg.isAvailable());
        if (transcoding.isEmpty()) return OpenResult.failed("PROBLEM_CONVERT_FILE");

        if (transcoding.get().isPassthrough()) {
            boolean stripHeader = stripHeader(type, transcoding.get().streamFormat());
            song.setStripHeader(stripHeader);
            currentStreams.set(playerId, stripHeader ? target.withoutHeader() : target);
            return OpenResult.opened(song.getStreamUrl());
        }

        FfmpegCommand.Options options = new FfmpegCommand.Options(target.audioFile(), type,
                target.startMs() != null ? target.startMs() / 1000.0 : 0,
                target.endMs() != null ? target.endMs() / 1000.0 : null, rateLimit, sampleRate, maxSampleSize);
        try {
            TranscodedStream converted = ffmpeg.start(FfmpegCommand.arguments(transcoding.get(), options), null);
            currentSource = converted;
            currentStreams.set(playerId, new TranscodedStreamTarget(converted, transcoding.get().streamFormat()));
            Integer rate = sampleRate != null ? sampleRate : track != null ? track.getSamplerate() : null;
            song.setConversion(new Song.Conversion(convertedFormat(transcoding.get().streamFormat(), rate),
                    FfmpegCommand.bitrate(transcoding.get(), options, rate)));
            return OpenResult.opened(song.getStreamUrl());
        } catch (IOException e) {
            LOGGER.warn("{}: cannot convert {}: {}", playerId, target.audioFile(), e.getMessage());
            return OpenResult.failed("PROBLEM_CONVERT_FILE");
        }
    }

    /**
     * Perl: TranscodingHelper::getConvertCommand2 stripHeader for the rule "-" — a WAV or AIFF as pcm gets only its
     * samples (the player would take the header and the chunks after the samples for sound), an AIFF as aif
     * too if the player cannot take a WAV. TODO Perl: the NOHEADER extension of a custom rule (convert.conf E:)
     */
    private boolean stripHeader(String type, String streamFormat) {
        boolean pcmFile = "wav".equals(type) || "aif".equals(type);
        return pcmFile && "pcm".equals(streamFormat)
                || "aif".equals(type) && "aif".equals(streamFormat) && !device.profile().formats().contains("wav");
    }

    /**
     * Perl: CapabilitiesHelper::supportedFormats, with the server pref prioritizeNative (default 1) the source's own
     * format first.
     */
    private List<String> playerFormats(String type) {
        List<String> formats = device.profile().formats();
        return settings.prioritizeNative() ? TranscodeTable.prioritizeNative(type, formats) : formats;
    }

    /** The strm values of what ffmpeg produces: FLAC, MP3 or 16-bit stereo PCM (pcm little, aif big endian) */
    private static StreamFormat convertedFormat(String format, Integer sampleRate) {
        if ("pcm".equals(format) || "aif".equals(format)) {
            return new StreamFormat(format, sampleRate != null ? sampleRate : Integer.valueOf(44100), 16, 2, null, null);
        }
        return new StreamFormat(format, sampleRate, null, null, null, null);
    }

    /**
     * Perl: TranscodingHelper::_rateLimit with Prefs::maxRate — the player pref maxBitrate (unset: the device's
     * default); mp3/wma under the limit need none.
     */
    private int rateLimit(String type, int bitrateBps) {
        Integer pref = settings.maxBitrate();
        int maxRate = pref != null ? pref : device.defaultMaxBitrate();
        if (maxRate == 0) return 0;
        if (("mp3".equals(type) || "wma".equals(type)) && maxRate >= bitrateBps / 1000) return 0;
        return maxRate;
    }

    /**
     * Perl: CapabilitiesHelper::samplerateLimit — the player's maximum if the track is above it (a 44.1 kHz family
     * track goes to the 44.1 kHz multiple of a 48 kHz family maximum); null if it fits.
     */
    private Integer samplerateLimit(Track track) {
        Integer srate = track != null ? track.getSamplerate() : null;
        if (srate == null || srate == 0) return null;
        int maxRate = device.profile().maxSampleRate();
        if (maxRate > 0 && maxRate < srate) {
            if (maxRate % 12000 == 0 && srate % 11025 == 0) maxRate = maxRate * 11025 / 12000;
            return maxRate;
        }
        return null;
    }

    /**
     * The ICY titles of one opened remote stream (Perl: HTTP::parseMetadata → Music::Info::setCurrentTitle): the first
     * at once, later ones when the player's buffer has played out (Perl: setDelayedCallback). They belong to the
     * stream: once {@link #close} has ended it, no title arrives any more, also none that waits in the mailbox or for
     * its delay (another station or a stop must not get the old title). Perl leaves the timer running; the stale
     * title is not visible there either, because the next song sets its own. In the player's mailbox.
     */
    private final class StreamTitles {

        private final Song song;
        private final List<ScheduledFuture<?>> delayed = new ArrayList<>();
        /** The stream the titles come from, set once it is open */
        private RemoteStream stream;
        private boolean active;
        private String pendingTitle;
        private boolean ended;

        StreamTitles(Song song) {
            this.song = song;
        }

        void activate() {
            if (ended) return;
            active = true;
            if (pendingTitle != null) {
                String title = pendingTitle;
                pendingTitle = null;
                received(title);
            }
        }

        void received(String title) {
            if (ended) return;
            if (!active) {
                pendingTitle = title;
                return;
            }
            long delayMs = song.getStreamTitle() == null ? 0 : bufferDelayMs(song);
            if (delayMs > 0) {
                delayed.removeIf(Future::isDone);
                delayed.add(mailbox.schedule(() -> apply(title), Duration.ofMillis(delayMs)));
            } else {
                apply(title);
            }
        }

        /** Perl: setCurrentTitle — the player tells a title only if it is new for the URL (also from another player) */
        private void apply(String title) {
            if (ended || title.equals(song.getStreamTitle())) return;
            song.setStreamTitle(title);
            if (remoteTitles.titleChanged(playerId, song.getItem().url(), title)) {
                events.accept(new PlayerEvent.StreamTitleChanged(playerId, title));
            }
        }

        /** The stream is closed: the titles still to come are dropped, the song has no stream any more */
        void end() {
            ended = true;
            delayed.forEach(timer -> timer.cancel(false));
            delayed.clear();
            if (stream != null && song.getRemoteStream() == stream) song.setRemoteStream(null);
        }
    }

    /**
     * Perl: Music::Info::getStreamDelay — how long the player plays what it has: the decode buffer at the bitrate it
     * gets (default 128 kbit/s) and the output buffer at 44.1 kHz, 8 bytes a frame
     */
    private long bufferDelayMs(Song song) {
        int bitrate = song.streamBitrate() > 0 ? song.streamBitrate() : 128_000;
        double decode = device.bufferFullness() / (double) (bitrate / 8);
        double output = device.outputBufferFullness() / (44_100.0 * 8);
        return (long) ((decode + output) * 1000);
    }

    /**
     * What /stream serves: the audio file, for a CUE track the slice of the file (Perl: the "#start-end" anchor of
     * the track URL), from the seek position on if given.
     */
    private static StreamTarget buildTarget(Song song, SeekData seek) {
        String url = song.getStreamUrl();
        int hashPos = url.lastIndexOf('#');
        Path audioPath = FileProtocol.path(hashPos >= 0 ? url.substring(0, hashPos) : url);
        // Perl: restartOffset — the whole file again from the bytes the player has
        if (seek != null && seek.restarts()) return new StreamTarget(audioPath, null, null, seek.restartOffset());
        long seekMs = seek != null ? Math.round(seek.timeOffset() * 1000) : 0;

        Track track = song.getTrack();
        if (track != null && Boolean.TRUE.equals(track.getCueTrack())) {
            long startMs = track.getStartOffset() != null ? track.getStartOffset() : 0L;
            return new StreamTarget(audioPath, startMs + seekMs, track.getEndOffset());
        }
        return new StreamTarget(audioPath, seekMs > 0 ? seekMs : null, null);
    }
}
