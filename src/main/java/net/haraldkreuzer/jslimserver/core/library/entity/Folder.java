package net.haraldkreuzer.jslimserver.core.library.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;

/**
 * A folder of the music folders, made when it is browsed (Perl: a track with content_type 'dir',
 * Slim::Schema->objectForUrl of a directory). Its id is the folder_id of the clients (musicfolder, playlistcontrol,
 * folderinfo). Schema: db/migration V2.
 */
@Entity
@Table(name = "folders", indexes = @Index(name = "foldersUrlIndex", columnList = "url"))
@Getter
@Setter
@NoArgsConstructor
public class Folder implements LibraryItem {

    /** Perl's content type of a folder */
    public static final String CONTENT_TYPE = "dir";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** the file:// URL of the folder */
    @Column(nullable = false, unique = true)
    private String url;

    /** Perl: plainTitle — the folder's name */
    private String title;

    /** the folder's modification time (epoch seconds) when it was last browsed */
    private Long timestamp;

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
    public String path() {
        return FileUrls.pathFromFileURL(url).toString();
    }

    @Override
    public String contentType() {
        return CONTENT_TYPE;
    }
}
