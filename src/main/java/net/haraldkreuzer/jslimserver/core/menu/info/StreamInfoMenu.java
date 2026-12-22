package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.library.RemoteTrack;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Detail;
import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry.Folder;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.streaming.FileUrls;
import net.haraldkreuzer.jslimserver.core.streaming.RemoteMetadata;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The information on a stream, or on an input of the player, and what can be done with it (Perl: Slim::Menu::TrackInfo
 * for a RemoteTrack): the entries of the {@link TrackInfoMenu} a stream can fill, at the same places, with what the
 * handler of its URL tells ({@link RemoteMetadata}).
 */
@Service
public class StreamInfoMenu extends InfoMenu<StreamInfoMenu.About> {

    /**
     * The stream of the menu
     *
     * @param title         the title of its entry, e.g. the name of the station
     * @param metadata      what the handler of its URL tells, null if nothing (an input of the player)
     * @param queuePosition its position if it was chosen from the play queue (Perl: menuContext playlist)
     */
    public record About(RemoteTrack track, String title, RemoteMetadata metadata, OptionalInt queuePosition) {

        private <T> T told(Function<RemoteMetadata, T> field) {
            return metadata != null ? field.apply(metadata) : null;
        }
    }

    public StreamInfoMenu(PlayQueueEntries playQueue, BitrateEntry bitrate) {
        register(Provider.<About>after("addtrack", "top",
                (c, a) -> playQueue.addToEnd(c, a.queuePosition(), a.track().getId())).onlyAsActionEntries());
        register(new Provider<>("addtracknext", null, "playitem", null, null, true,
                (c, a) -> playQueue.playNext(c, a.queuePosition(), a.track().getId())));
        register(new Provider<>("playitem", null, "contributors", null, null, true,
                (c, a) -> playQueue.play(c, a.queuePosition(), a.track().getId())));
        register(Provider.after("contributors", "top", (c, a) -> detail("ARTIST", a.told(RemoteMetadata::artist))));
        register(Provider.after("album", "contributors", (c, a) -> detail("ALBUM", a.told(RemoteMetadata::album))));
        register(Provider.after("moreinfo", "album",
                (c, a) -> List.of(new Folder(MenuText.token("MOREINFO"), List.of(), true))));
        register(moreInfo("type", "moreinfo", StreamInfoMenu::type));
        register(moreInfo("duration", "type", (c, a) -> detail("LENGTH", a.track().duration())));
        register(moreInfo("bitrate", "duration",
                (c, a) -> bitrate.of(c, a.track().getUrl(), a.told(RemoteMetadata::bitrate), null)));
        register(moreInfo("url", "bitrate", (c, a) -> detail("URL", FileUrls.unescape(a.track().getUrl()))));
        // Perl: infoRemoteTitle
        register(Provider.after("remotetitle", "album", (c, a) -> detail("TITLE", a.told(RemoteMetadata::title))));
    }

    private static Provider<About> moreInfo(String name, String after,
                                            BiFunction<MenuContext, About, List<DisplayEntry>> items) {
        return new Provider<>(name, after, null, null, "moreinfo", false, items);
    }

    private static List<DisplayEntry> detail(String label, String value) {
        return value == null || value.isEmpty() ? List.of() : List.of(new Detail(label, MenuText.text(value)));
    }

    @Override
    protected String name() {
        return "SONG_INFO";
    }

    @Override
    protected MenuText title(MenuContext context, About about) {
        return MenuText.text(about.title());
    }

    /** Perl: infoContentType — the format of the stream; not known yet: the type its handler tells, else unknown */
    private static List<DisplayEntry> type(MenuContext context, About about) {
        String format = about.track().contentType();
        String type = format != null ? format : about.told(RemoteMetadata::type);
        if (type == null) type = "unk";
        return List.of(new Detail("TYPE", MenuText.tokenOr(type.toUpperCase(Locale.ROOT), type)));
    }
}
