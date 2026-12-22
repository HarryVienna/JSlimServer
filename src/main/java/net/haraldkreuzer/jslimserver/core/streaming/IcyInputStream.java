package net.haraldkreuzer.jslimserver.core.streaming;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The audio of an ICY stream: every {@code metaint} bytes the station inserts a metadata block (one length byte ×16,
 * then e.g. {@code StreamTitle='Title / Artist';}). They are taken out here; a new StreamTitle goes to the listener.
 * Perl: Slim::Player::Protocols::HTTP readMetaData, parseMetadata.
 */
public final class IcyInputStream extends FilterInputStream {

    private static final Pattern STREAM_TITLE = Pattern.compile("StreamTitle='(.*?)'(;|$)", Pattern.DOTALL);
    private static final Pattern TUNEIN_TEXT = Pattern.compile("(.*?)- text=\"(.*?)\".*", Pattern.DOTALL);
    private static final Pattern LINE_BREAKS = Pattern.compile("\\s*[\\r\\n]+\\s*");
    private static final Pattern WORD_START = Pattern.compile("(^\\w)|(\\s\\w)|(-\\w)");

    private final int metaint;
    private final Consumer<String> titleListener;
    private int untilMeta;
    private String lastTitle;

    public IcyInputStream(InputStream in, int metaint, Consumer<String> titleListener) {
        super(in);
        this.metaint = metaint;
        this.titleListener = titleListener;
        this.untilMeta = metaint;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (untilMeta == 0 && !readMetadata()) return -1;
        int n = in.read(b, off, Math.min(len, untilMeta));
        if (n > 0) untilMeta -= n;
        return n;
    }

    /** Reads the metadata block at the boundary; false at the end of the stream */
    private boolean readMetadata() throws IOException {
        int lengthByte = in.read();
        if (lengthByte < 0) return false;
        int size = lengthByte * 16;
        byte[] meta = in.readNBytes(size);
        if (meta.length < size) return false;
        untilMeta = metaint;
        if (size > 0) {
            String title = streamTitle(decode(meta));
            if (title != null && !title.equals(lastTitle)) {
                lastTitle = title;
                titleListener.accept(title);
            }
        }
        return true;
    }

    /** Perl: Slim::Utils::Unicode::utf8decode_guess — UTF-8, else Latin-1 */
    static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    /** Perl: parseMetadata — the StreamTitle, cleaned up like the LMS; null if there is none */
    static String streamTitle(String metadata) {
        Matcher m = STREAM_TITLE.matcher(metadata.replace("\0", ""));
        if (!m.find()) return null;
        String title = m.group(1);

        // Some stations provide TuneIn enhanced metadata (TPID, itunesTrackID, etc.) in the title - remove it
        Matcher tunein = TUNEIN_TEXT.matcher(title);
        if (tunein.matches()) title = tunein.group(1) + " - " + tunein.group(2);

        // Bug 15896, a stream had CRLF in the metadata
        title = LINE_BREAKS.matcher(title).replaceAll("");

        // capitalize titles that are all lowercase
        if (title.toLowerCase(Locale.ROOT).equals(title)) {
            title = WORD_START.matcher(title).replaceAll(r -> r.group().toUpperCase(Locale.ROOT));
        }

        title = title.trim();
        return title.isEmpty() ? null : title;
    }

    @Override
    public long skip(long n) throws IOException {
        byte[] buf = new byte[(int) Math.min(n, 8192)];
        int read = read(buf, 0, buf.length);
        return Math.max(read, 0);
    }

    @Override
    public boolean markSupported() {
        return false;
    }
}
