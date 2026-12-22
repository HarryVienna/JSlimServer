package net.haraldkreuzer.jslimserver.core.format;

/**
 * The bytes of a file to stream for a time range: first the header [headerStart, headerEnd) if any (Perl:
 * getInitialAudioBlock), then [start, end).
 *
 * @param end -1 for the end of the file
 */
public record StreamRange(long headerStart, long headerEnd, long start, long end) {

    public static StreamRange whole() {
        return new StreamRange(0, 0, 0, -1);
    }

    public boolean hasHeader() {
        return headerEnd > headerStart;
    }
}
