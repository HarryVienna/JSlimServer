package net.haraldkreuzer.jslimserver.control.menu;

import jakarta.validation.Validation;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings;
import net.haraldkreuzer.jslimserver.core.library.LibrarySettings.Browse.JiveAlbumSort;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.control.dispatch.Operation;
import net.haraldkreuzer.jslimserver.control.dispatch.Request;
import net.haraldkreuzer.jslimserver.control.dispatch.RequestStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The album order of the menus on Jive (Perl: Jive.pm albumSortSettingsMenu, jiveSetAlbumSort; pref jivealbumsort) */
class JiveAlbumSortTest {

    @TempDir
    Path prefs;

    private SettingsStore settings;
    private JiveSettingsRenderer renderer;

    private void start() {
        settings = new SettingsStore(prefs, Validation.buildDefaultValidatorFactory().getValidator(), event -> { });
        renderer = new JiveSettingsRenderer(null, TestTexts.TRANSLATIONS, null, settings, null, null);
    }

    private static Request request(String command, Map<String, Object> params) {
        return new Request(null, Operation.of(command, false), new HashMap<>(params));
    }

    /** Perl: sort keys %sortMethods — album, artflow, artistalbum; the setting is the checked one */
    @Test
    @SuppressWarnings("unchecked")
    void theMenuOffersTheThreeOrders_theSettingChecked() {
        start();
        Request request = request("jivealbumsortsettings", Map.of());

        renderer.albumSortSettingsMenu(request);

        List<Map<String, Object>> items = (List<Map<String, Object>>) request.getResult("item_loop");
        assertThat(items).extracting(item -> item.get("text")).containsExactly(TestTexts.TRANSLATIONS.text("ALBUM"),
                TestTexts.TRANSLATIONS.text("SORT_ARTISTYEARALBUM"), TestTexts.TRANSLATIONS.text("SORT_ARTISTALBUM"));
        assertThat(items).extracting(item -> item.get("radio")).containsExactly(1, 0, 0);
        assertThat(request.getResult("count")).isEqualTo(3);
    }

    @Test
    void choosingAnOrderSetsIt() {
        start();
        Request request = request("jivesetalbumsort", Map.of("sortMe", "artistalbum"));

        renderer.jiveSetAlbumSort(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.DONE);
        assertThat(settings.get(LibrarySettings.AREA).browse().jiveAlbumSort()).isEqualTo(JiveAlbumSort.ARTIST_ALBUM);
    }

    @Test
    void anUnknownOrderChangesNothing() {
        start();
        Request request = request("jivesetalbumsort", Map.of("sortMe", "year"));

        renderer.jiveSetAlbumSort(request);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.BAD_PARAMS);
        assertThat(settings.get(LibrarySettings.AREA).browse().jiveAlbumSort()).isEqualTo(JiveAlbumSort.ALBUM);
    }
}
