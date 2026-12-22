package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.library.ListPage;
import net.haraldkreuzer.jslimserver.core.library.MusicFolders;import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The LMS form of browsing the media folders (group D): mediafolder and musicfolder — the parameters become a
 * query of {@link MusicFolders}, its entries the folder_loop with its tags (Perl: Slim::Control::Queries
 * mediafolderQuery, musicfolderQuery).
 */
@Component
public class MediaFolderRequests implements CommandRegistrar {

    private final MusicFolders musicFolders;

    public MediaFolderRequests(MusicFolders musicFolders) {
        this.musicFolders = musicFolders;
    }

    @Override
    public void register(CommandRegistry registry) {
        registry.addDispatch(List.of("mediafolder", "_index", "_quantity"), 0, 1, 1, this::mediafolder);
        // Perl: musicfolder is only here for backwards compatibility - it's calling mediafolder internally
        registry.addDispatch(List.of("musicfolder", "_index", "_quantity"), 0, 1, 1, this::mediafolder);
    }

    /** Perl: Queries.pm mediafolderQuery (musicfolderQuery is only here for backwards compatibility and calls it) */
    public void mediafolder(Request request) {
        // check this is the correct query.
        if (request.isNotQuery(List.of(List.of("mediafolder"))) && request.isNotQuery(List.of(List.of("musicfolder")))) {
            request.setStatus(RequestStatus.BAD_DISPATCH);
            return;
        }

        // get our parameters
        String folderId = request.getParam("folder_id");
        String type     = PerlUtils.isTrue(request.getParam("type")) ? request.getParam("type") : "";
        String tags     = PerlUtils.isTrue(request.getParam("tags")) ? request.getParam("tags") : "";

        // duration is not available for anything but audio files
        if (!type.isEmpty() && !type.equals("audio")) tags = tags.replaceFirst("d", "");

        MusicFolders.Query query = new MusicFolders.Query(
                PerlUtils.isTrue(folderId) ? (long) PerlUtils.toNumber(folderId) : null, request.getParam("url"), type,
                PerlUtils.isTrue(request.getParam("recursive")), PerlUtils.isTrue(request.getParam("return_top")));
        ListPage<MusicFolders.Entry> page = musicFolders.page(query,
                QueryParams.range(request.getParams().get("_index"), request.getParams().get("_quantity")));

        String loopname = "folder_loop";
        int chunkCount = 0;
        for (MusicFolders.Entry entry : page.items()) {
            request.addResultLoop(loopname, chunkCount, "id", entry.id());
            request.addResultLoop(loopname, chunkCount, "filename", entry.name());
            request.addResultLoop(loopname, chunkCount, "type", switch (entry.kind()) {
                case FOLDER -> "folder";
                case PLAYLIST -> "playlist";
                case MEDIA -> type;
                case TRACK -> "track";
                case UNKNOWN -> "unknown";
            });

            if (tags.contains("c")) request.addResultLoop(loopname, chunkCount, "coverid", entry.coverId());
            if (tags.contains("d")) request.addResultLoop(loopname, chunkCount, "duration", entry.duration());
            if (tags.contains("s")) request.addResultLoop(loopname, chunkCount, "textkey", entry.textKey());
            if (tags.contains("u")) request.addResultLoop(loopname, chunkCount, "url", entry.url());
            if (tags.contains("t")) request.addResultLoop(loopname, chunkCount, "title", entry.name());

            // Perl: the content type as 'ct' here, not as 'type' like the other queries (kept for its clients)
            if (tags.contains("o")) request.addResultLoop(loopname, chunkCount, "ct", entry.contentType());

            chunkCount++;
        }

        request.addResult("count", page.total());

        request.setStatus(RequestStatus.DONE);
    }
}
