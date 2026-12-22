package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.library.RemoteTracks;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * The popups of the LMS when something is added to the play queue: playlist add|insert of a stream (Perl:
 * Commands.pm playlistXitemCommand) and adding or inserting all entries of a list (Perl: XMLBrowser _addingToPlaylist).
 * Used by playlist add|insert and by playing an entry of a menu (BrowseLibraryRequests).
 */
@Component
public class PlaylistPopups {

    private final Translations translations;
    private final ProtocolHandlers protocols;
    private final RemoteTracks remoteTracks;

    public PlaylistPopups(Translations translations, ProtocolHandlers protocols, RemoteTracks remoteTracks) {
        this.translations = translations;
        this.protocols = protocols;
        this.remoteTracks = remoteTracks;
    }

    /**
     * Perl: playlistXitemCommand add — "Adding to the end of the playlist" with the title, for a stream only; shown
     * before the entry is added
     */
    public void addingStream(Player client, String path, String title) {
        if (!isRemoteStream(path)) return;
        String insert = remoteTitle(path, title);
        DisplayParts parts = DisplayParts.ofPopup(
                new Popup.Play(List.of(translations.text("JIVE_POPUP_ADDING_TO_PLAYLIST", insert))));
        parts.line = Arrays.asList(translations.text("ADDING_TO_PLAYLIST"), insert);
        Display.showBriefly(client, parts, 0);
    }

    /** Perl: playlistXitemCommand insert — "… to play next" with the title, for a stream only; after the insert */
    public void insertingStream(Player client, String path, String title) {
        if (!isRemoteStream(path)) return;
        String msg = translations.text("JIVE_POPUP_ADDING_TO_PLAY_NEXT", remoteTitle(path, title));
        DisplayParts parts = DisplayParts.ofPopup(new Popup.Play(List.of(msg)));
        parts.line = List.of(msg.split("\n"));
        Display.showBriefly(client, parts, 0);
    }

    /**
     * Perl: XMLBrowser _addingToPlaylist($client, $action, $title, $icon) — adding (add, addall) or inserting all
     * entries of a list: the list's title, and its image through the proxy (else the cover icon)
     */
    public void addingToPlaylist(Player client, String method, String title, String icon) {
        boolean add = method.contains("add");
        DisplayParts parts = DisplayParts.ofPopup(new Popup.Added(
                translations.text(add ? "JIVE_POPUP_ADDING" : "JIVE_POPUP_TO_PLAY_NEXT"), title,
                Popup.Badge.PLAYLIST, icon));
        parts.line = List.of(translations.text(add ? "ADDING_TO_PLAYLIST" : "INSERT_TO_PLAYLIST"));
        Display.showBriefly(client, parts, 0);
    }

    /** Perl: isRemoteURL($path) && !isDigitalInput($path) && !isLineIn($path) — the handler is no input */
    private boolean isRemoteStream(String path) {
        return protocols.isRemoteURL(path)
                && protocols.handlerFor(path).filter(ProtocolHandler::isInput).isEmpty();
    }

    /** Perl: Slim::Music::Info::title($path) || $path — the title given with the command, else the known one */
    private String remoteTitle(String path, String title) {
        if (title != null) return title;
        RemoteTrack track = remoteTracks.fetch(path);
        return track != null && PerlUtils.isTrue(track.getTitle()) ? track.getTitle() : path;
    }
}
