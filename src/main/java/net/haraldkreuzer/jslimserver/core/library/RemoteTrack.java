package net.haraldkreuzer.jslimserver.core.library;

import net.haraldkreuzer.jslimserver.core.library.entity.TrackItem;

import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import lombok.Getter;
import lombok.Setter;

/**
 * Perl: Slim::Schema::RemoteTrack — a track that is not stored in the database (remote streams and
 * volatile tmp:// files). Lives only in memory, known through {@link RemoteTracks}; the id is negative.
 * The fields are volatile: the track is shared, and the scanner or a request may set its title while players read it.
 */
@Getter
@Setter
public class RemoteTrack implements TrackItem {

    private final String url;
    private final long id;
    private volatile String contentType;
    /** The image of where it was chosen, e.g. the logo of a station (Perl: the cache remote_image_$url), null if none */
    private volatile String image;
    /** Bits per second of its stream (Perl: bitrate), null until the stream was open or if it does not tell one */
    private volatile Integer bitrate;
    private volatile Double secs = 0.0;
    /** Perl: title, titlesort, titlesearch accessors */
    private volatile String title;
    private volatile String titlesort;
    private volatile String titlesearch;

    /** Made by {@link RemoteTracks}, which gives the id */
    RemoteTrack(String url, long id) {
        this.url = url;
        this.id = id;
    }

    /** The title and image of where the URL was chosen; one that is not given stays as it was */
    public void describe(String title, String image) {
        if (title != null && !title.isEmpty()) this.title = title;
        if (image != null) this.image = image;
    }

    @Override
    public Long id() {
        return id;
    }

    @Override
    public String url() {
        return url;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public String contentType() {
        return contentType;
    }

    @Override
    public Double secs() {
        return secs;
    }

    /** Perl: RemoteTrack path — the file path of a tmp:// URL, else the URL */
    @Override
    public String path() {
        if (url.startsWith("tmp")) {
            return FileUrls.pathFromFileURL("file" + url.substring(3)).toString();
        }
        return url;
    }

    /** Perl: RemoteTrack coverid { $_[0]->id } — LMS outputs it as a string ('rt_' . $self->id uses the id as string) */
    @Override
    public String coverid() {
        return String.valueOf(id);
    }

    /**
     * Perl: RemoteTrack duration — "m:ss" if secs > 0; otherwise the sub returns the false value of its
     * condition, the empty string.
     */
    @Override
    public String duration() {
        if (secs != null && secs > 0) {
            return String.format("%d:%02d", (long) (secs / 60), (long) (secs % 60));
        }
        return "";
    }
}
