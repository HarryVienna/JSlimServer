package net.haraldkreuzer.jslimserver.control.menu;

import net.haraldkreuzer.jslimserver.core.menu.BrowseNode;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.LibraryRef;
import net.haraldkreuzer.jslimserver.core.menu.MenuItem;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Presentation model of a menu entry for Jive / CLI rendering (Perl: an item of an XMLBrowser feed). Constructed
 * via {@link #browse(BrowseNode, String)}, {@link #info(DisplayEntry, String)} or {@link #text(String)} builders
 * rather than positional multi-null constructors.
 */
record JiveItem(MenuItem source, String name, String name2, String title, String type, Media media,
                String textkey, String favoritesUrl, boolean playall, MenuActions itemActions,
                boolean feed, boolean playlist, String url, Values values, String cachesearch,
                LibraryRef list, List<BrowseNode> children, String searchParam, Info info) {

    /** Perl: an empty hash — an item outside the page, or no item */
    static final JiveItem EMPTY = new Builder(null, null).build();

    /** Media references attached to an item (icon path/URL, cover image URL, library artwork track id). */
    record Media(String icon, String image, String artworkTrackId) {
        static final Media NONE = new Media(null, null, null);
    }

    /** Starts building a Jive item for a browsable feed node. */
    static Builder browse(BrowseNode source, String name) {
        return new Builder(source, name);
    }

    /** Starts building a Jive item for an info-menu entry. */
    static Builder info(DisplayEntry source, String name) {
        return new Builder(source, name);
    }

    /** A plain text item without source (e.g. an "Empty" placeholder). */
    static JiveItem text(String name) {
        return new Builder(null, name).type("text").build();
    }

    /** A plain text item whose display string sits in {@code title} (Perl: _generic empty list). */
    static JiveItem emptyTitled(String title) {
        return new Builder(null, null).title(title).type("text").build();
    }

    String icon() {
        return media.icon();
    }

    String image() {
        return media.image();
    }

    String artworkTrackId() {
        return media.artworkTrackId();
    }

    Object field(String key) {
        return values.get(key);
    }

    /** Perl: $item->{play} || $item->{playlist} || type audio || type playlist */
    boolean playable() {
        return playlist || "audio".equals(type) || "playlist".equals(type);
    }

    static final class Builder {
        private final MenuItem source;
        private final String name;
        private String name2;
        private String title;
        private String type;
        private String icon;
        private String image;
        private String artworkTrackId;
        private String textkey;
        private String favoritesUrl;
        private boolean playall;
        private MenuActions itemActions;
        private boolean feed;
        private boolean playlist;
        private String url;
        private Values values = Values.NONE;
        private String cachesearch;
        private LibraryRef list;
        private List<BrowseNode> children;
        private String searchParam;
        private Info info = Info.NONE;

        private Builder(MenuItem source, String name) {
            this.source = source;
            this.name = name;
        }

        Builder name2(String name2) { this.name2 = name2; return this; }
        Builder title(String title) { this.title = title; return this; }
        Builder type(String type) { this.type = type; return this; }
        Builder icon(String icon) { this.icon = icon; return this; }
        Builder image(String image) { this.image = image; return this; }
        Builder artworkTrackId(String artworkTrackId) { this.artworkTrackId = artworkTrackId; return this; }
        Builder textkey(String textkey) { this.textkey = textkey; return this; }
        Builder favoritesUrl(String favoritesUrl) { this.favoritesUrl = favoritesUrl; return this; }
        Builder playall() { this.playall = true; return this; }
        Builder itemActions(MenuActions itemActions) { this.itemActions = itemActions; return this; }
        Builder feed() { this.feed = true; return this; }
        Builder feed(boolean feed) { this.feed = feed; return this; }
        Builder playlist() { this.playlist = true; return this; }
        Builder playlist(boolean playlist) { this.playlist = playlist; return this; }
        Builder url(String url) { this.url = url; return this; }
        Builder values(Values values) { this.values = values; return this; }
        Builder cachesearch(String cachesearch) { this.cachesearch = cachesearch; return this; }
        Builder list(LibraryRef list) { this.list = list; return this; }
        Builder children(List<BrowseNode> children) { this.children = children; return this; }
        Builder searchParam(String searchParam) { this.searchParam = searchParam; return this; }
        Builder info(Info info) { this.info = info; return this; }

        JiveItem build() {
            Media media = icon == null && image == null && artworkTrackId == null
                    ? Media.NONE : new Media(icon, image, artworkTrackId);
            return new JiveItem(source, name, name2, title, type, media, textkey, favoritesUrl, playall,
                    itemActions, feed, playlist, url, values, cachesearch, list, children, searchParam, info);
        }
    }

    /**
     * Perl: the keys of an item the variables of the actions read (commonVariables, variables): its id, name, url,
     * play_index and remote.
     */
    record Values(Object id, String name, String url, Integer playIndex, Integer remote) {

        static final Values NONE = new Values(null, null, null, null, null);

        static Values id(Object id) {
            return new Values(id, null, null, null, null);
        }

        Object get(String key) {
            return switch (key) {
                case "id" -> id;
                case "name" -> name;
                case "url" -> url;
                case "play_index" -> playIndex;
                case "remote" -> remote;
                default -> throw new IllegalArgumentException("no variable of an item: " + key);
            };
        }
    }

    /**
     * Perl: the keys the info menus set (Slim::Menu::TrackInfo …): a label before the name, the name in the text area
     * above the list (wrap), the style of a play control, the window after its items, whether it opens as a context
     * menu, and its own Jive actions.
     */
    record Info(String label, boolean wrap, String playcontrol, String nextWindow, boolean contextMenu,
                JiveActions jive) {

        static final Info NONE = new Info(null, false, null, null, false, null);

        static Info labelled(String label, boolean wrap) {
            return new Info(label, wrap, null, null, false, null);
        }

        static Info contextMenu(boolean contextMenu) {
            return contextMenu ? new Info(null, false, null, null, true, null) : NONE;
        }

        static Info withJive(JiveActions actions) {
            return new Info(null, false, null, null, false, actions);
        }
    }

    /** The buttons of SqueezePlay an entry's own actions answer (Perl: the keys of $item->{jive}{actions}) */
    enum Button {
        GO("go"), PLAY("play"), ADD("add"), ADD_HOLD("add-hold"), DO("do");

        final String key;

        Button(String key) {
            this.key = key;
        }
    }

    /** A command of a button: for the player (player 0) or not, with its params and the window that follows */
    record JiveCommand(boolean player, List<Object> cmd, Map<String, Object> params, String nextWindow) {

        Map<String, Object> json() {
            Map<String, Object> json = new LinkedHashMap<>();
            if (player) json.put("player", 0);
            json.put("cmd", cmd);
            if (params != null) json.put("params", params);
            if (nextWindow != null) json.put("nextWindow", nextWindow);
            return json;
        }
    }

    /**
     * Perl: $item->{jive} — the entry's own Jive actions, which XMLBrowser copies as they are, its style and whether
     * it shows the big artwork.
     */
    record JiveActions(Map<Button, JiveCommand> actions, String style, boolean showBigArtwork) {

        /** The same command for every button given */
        static JiveActions of(JiveCommand command, String style, Button... buttons) {
            Map<Button, JiveCommand> actions = new EnumMap<>(Button.class);
            for (Button b : buttons) actions.put(b, command);
            return new JiveActions(actions, style, false);
        }
    }
}
