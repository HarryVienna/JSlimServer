package net.haraldkreuzer.jslimserver.core.format;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Ogg Vorbis and Ogg Opus (Perl: Slim::Formats::Ogg getTag, which Slim::Formats::OggOpus inherits; Audio::Scan 1.02
 * src/ogg.c _ogg_parse and src/opus.c _opus_parse — as bundled with LMS 8.3.0): the identification header, the
 * comments of the header pages, the length from the granule position near the end of the file.
 * <p>
 * Like Audio::Scan: Vorbis takes the first page it finds in the last 2 × blocksize_0 bytes (for a short file not the
 * last page, so the length is short too); Opus looks for the last page from the end in steps of 8500 bytes and takes
 * the pre-skip off. TODO Perl: Ogg FLAC (ogg_type flac — read as FLAC, content type ogf).
 */
public final class OggFormat {

    private static final int HEADER = 28;

    /** Perl: Slim::Formats::Ogg %tagMapping */
    private static final String[][] TAG_MAPPING = {
            {"TRACKNUMBER", "TRACKNUM"}, {"DISCNUMBER", "DISC"}, {"URL", "URLTAG"}, {"BPM", "BPM"},
            {"MUSICBRAINZ_SORTNAME", "ARTISTSORT"}, {"MUSICBRAINZ_ALBUMARTIST", "ALBUMARTIST"},
            {"MUSICBRAINZ_ALBUMARTISTID", "MUSICBRAINZ_ALBUMARTIST_ID"}, {"MUSICBRAINZ_ALBUMID", "MUSICBRAINZ_ALBUM_ID"},
            {"MUSICBRAINZ_ALBUMSTATUS", "MUSICBRAINZ_ALBUM_STATUS"}, {"MUSICBRAINZ_ALBUMTYPE", "MUSICBRAINZ_ALBUM_TYPE"},
            {"MUSICBRAINZ_ARTISTID", "MUSICBRAINZ_ARTIST_ID"}, {"MUSICBRAINZ_TRACKID", "MUSICBRAINZ_ID"},
            {"MUSICBRAINZ_TRMID", "MUSICBRAINZ_TRM_ID"}, {"DESCRIPTION", "COMMENT"},
            {"REPLAY GAIN", "REPLAYGAIN_TRACK_GAIN"}, {"PEAK LEVEL", "REPLAYGAIN_TRACK_PEAK"}, {"DISC #", "DISC"},
            {"ALBUM ARTIST", "ALBUMARTIST"}, {"TOTALDISCS", "DISCC"},
    };
    private static final Pattern YEAR_IN_DATE = Pattern.compile("^.*(\\d\\d\\d\\d).*$", Pattern.DOTALL);

    private OggFormat() {
    }

    /** Perl: Slim::Formats::Ogg getTag — empty without a length */
    public static Optional<FileMetadata> read(Path file, boolean opus, boolean withCover) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long fileSize = in.length();
            // Skip ID3 tags if any
            byte[] head = new byte[10];
            long offset = in.read(head) == 10 ? Id3Tags.v2Size(head) : 0;

            TrackTags.Builder tags = new TrackTags.Builder();
            List<FileMetadata.Picture> pictures = new ArrayList<>();
            ByteArrayOutputStream packet = new ByteArrayOutputStream();
            int vorbisType = 0, channels = 0, samplerate = 0, blocksize0 = 0, preskip = 0, serialno = 0;
            long bitrateUpper = 0, bitrateNominal = 0, bitrateLower = 0;
            int packets = 0, streams = 0;

            // the header pages, up to the first audio page
            while (true) {
                byte[] page = new byte[27];
                in.seek(offset);
                if (in.read(page) < 27) return Optional.empty();
                if (page[0] != 'O' || page[1] != 'g' || page[2] != 'g' || page[3] != 'S') return Optional.empty();
                int headerType = page[5];
                long granule = le64(page, 6);
                serialno = (int) le32(page, 14);
                if ((headerType & 0x02) != 0) streams++;
                if ((headerType & 0x01) == 0) packets++;
                // stop processing if we reach the 3rd packet and have no data
                if (packets > 2 * streams && packet.size() == 0) break;
                if (!opus && granule > 0 && granule != -1) {
                    // the end of the headers, the first audio page: the comments
                    if (packet.size() > 0) {
                        byte[] comments = packet.toByteArray();
                        FlacFormat.vorbisComments(comments, tags, pictures, withCover);
                    }
                    break;
                }
                int segments = page[26] & 0xff;
                byte[] table = new byte[segments];
                in.readFully(table);
                int length = 0;
                for (byte b : table) length += b & 0xff;
                byte[] data = new byte[length];
                in.readFully(data);
                offset += 27 + segments + length;
                packet.writeBytes(data);
                byte[] buf = packet.toByteArray();
                if (opus) {
                    if (buf.length > 8 && buf[0] == 'O') {
                        String magic = new String(buf, 1, 7, StandardCharsets.ISO_8859_1);
                        if (magic.equals("pusTags")) {
                            byte[] comments = new byte[buf.length - 8];
                            System.arraycopy(buf, 8, comments, 0, comments.length);
                            FlacFormat.vorbisComments(comments, tags, pictures, withCover);
                        } else if (magic.equals("pusHead") && buf.length >= 19) {
                            channels = buf[9] & 0xff;
                            preskip = (buf[10] & 0xff) | (buf[11] & 0xff) << 8;
                            samplerate = 48000; // Opus only supports 48k
                        } else {
                            return Optional.empty();
                        }
                    }
                    packet.reset();
                } else {
                    if (vorbisType == 0) {
                        if (buf.length < 7 || !new String(buf, 1, 6, StandardCharsets.ISO_8859_1).equals("vorbis")) {
                            return Optional.empty();
                        }
                        vorbisType = buf[0];
                        packet.reset();
                        packet.write(buf, 7, buf.length - 7);
                        buf = packet.toByteArray();
                    }
                    if (vorbisType == 1) {
                        if (buf.length < 23) return Optional.empty();
                        channels = buf[4] & 0xff;
                        samplerate = (int) le32(buf, 5);
                        bitrateUpper = (int) le32(buf, 9);
                        bitrateNominal = (int) le32(buf, 13);
                        bitrateLower = (int) le32(buf, 17);
                        blocksize0 = 2 << ((buf[21] & 0xF0) >> 4);
                        packet.reset();
                        vorbisType = 0;
                    }
                }
            }
            long audioOffset = offset;
            long audioSize = fileSize - audioOffset;

            long songLengthMs;
            long bitrateAverage;
            Optional<long[]> last = opus ? lastPageOpus(in, fileSize, audioOffset)
                    : firstPageNearEnd(in, fileSize, audioOffset, blocksize0 * 2L);
            if (last.isPresent() && last.get()[0] != 0 && samplerate > 0 && (int) last.get()[1] == serialno) {
                long granule = last.get()[0] - (opus ? preskip : 0);
                int length = (int) ((granule * 1.0 / samplerate) * 1000);
                songLengthMs = length & 0xFFFFFFFFL;
                bitrateAverage = length != 0 ? (long) (((audioSize & 0xFFFFFFFFL) * 1.0 / length) * 8000) : 0;
            } else if (!opus && bitrateNominal > 0) {
                // Use nominal bitrate
                songLengthMs = (int) ((audioSize * 8) / bitrateNominal) * 1000L;
                bitrateAverage = bitrateNominal;
            } else {
                songLengthMs = 0;
                bitrateAverage = 0;
            }
            if (songLengthMs <= 0) return Optional.empty();

            // Map tags
            for (String[] map : TAG_MAPPING) tags.rename(map[0], map[1]);
            // The year of the first date there is, parsed down to just the year; the original dates as in the LMS 8.5.2
            if (!tags.has("YEAR")) {
                Stream.of("ORIGINALYEAR", "ORIGINALDATE", "DATE").filter(tags::has).findFirst().ifPresent(name -> {
                    String date = tags.get(name).getFirst();
                    Matcher m = YEAR_IN_DATE.matcher(date);
                    tags.set("YEAR", List.of(m.matches() ? m.group(1) : date));
                });
            }
            // Perl: BITRATE = bitrate_average || bitrate_nominal; VBR_SCALE 1 if upper != lower, else 0
            long bitrate = bitrateAverage != 0 ? bitrateAverage : bitrateNominal;
            int vbrScale = !opus && bitrateUpper != bitrateLower ? 1 : 0;
            FileMetadata.Audio audio = new FileMetadata.Audio(songLengthMs, bitrate, Optional.of(vbrScale), samplerate,
                    Optional.empty(), Optional.of(channels), 0, fileSize);
            return Optional.of(new FileMetadata(tags.build(), audio, FlacFormat.cover(pictures)));
        }
    }

    /** Perl: ogg.c — the first page in the last bytes (avg_buf_size): its granule position and serial number */
    private static Optional<long[]> firstPageNearEnd(RandomAccessFile in, long fileSize, long audioOffset, long size)
            throws IOException {
        long start = fileSize > size ? fileSize - size : audioOffset;
        byte[] buf = new byte[(int) Math.min(size, fileSize - start)];
        in.seek(start);
        int read = in.read(buf);
        if (read <= 0) return Optional.empty();
        for (int i = 0; read - i >= 14 + 4; i++) {
            if (buf[i] == 'O' && buf[i + 1] == 'g' && buf[i + 2] == 'g' && buf[i + 3] == 'S') {
                return Optional.of(new long[]{le64(buf, i + 6), le32(buf, i + 14)});
            }
        }
        return Optional.empty();
    }

    /** Perl: opus.c — the last page, read from the end in steps of 8500 bytes */
    private static Optional<long[]> lastPageOpus(RandomAccessFile in, long fileSize, long audioOffset)
            throws IOException {
        final int bufSize = 8500;
        long seek = fileSize - bufSize;
        while (true) {
            if (seek < audioOffset) seek = audioOffset;
            byte[] buf = new byte[(int) Math.min(bufSize, fileSize - seek)];
            in.seek(seek);
            int read = in.read(buf);
            long granule = 0;
            long serial = 0;
            boolean found = false;
            for (int i = 0; read - i >= HEADER; i++) {
                if (buf[i] == 'O' && buf[i + 1] == 'g' && buf[i + 2] == 'g' && buf[i + 3] == 'S') {
                    granule = le64(buf, i + 6);
                    serial = le32(buf, i + 14);
                    found = true;
                }
            }
            if (found && granule != 0) return Optional.of(new long[]{granule, serial});
            if (seek == audioOffset) return Optional.empty();
            seek -= bufSize - HEADER;
        }
    }

    private static long le32(byte[] b, int pos) {
        return (b[pos] & 0xFFL) | (b[pos + 1] & 0xFFL) << 8 | (b[pos + 2] & 0xFFL) << 16 | (b[pos + 3] & 0xFFL) << 24;
    }

    private static long le64(byte[] b, int pos) {
        return le32(b, pos) | le32(b, pos + 4) << 32;
    }
}
