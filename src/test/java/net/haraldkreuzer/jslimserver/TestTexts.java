package net.haraldkreuzer.jslimserver;

import net.haraldkreuzer.jslimserver.core.alarm.AlarmTexts;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The texts and formats for tests without Spring: the default server settings (English, the default formats) */
public final class TestTexts {

    /** Settings that always have the defaults of the server */
    public static final SettingsStore DEFAULT_SETTINGS = defaultSettings();
    public static final Translations TRANSLATIONS = new Translations(DEFAULT_SETTINGS);
    public static final DateFormats DATE_FORMATS = new DateFormats(DEFAULT_SETTINGS);
    public static final MenuTexts MENU_TEXTS = new MenuTexts(TRANSLATIONS, DATE_FORMATS);
    public static final AlarmTexts ALARM_TEXTS = new AlarmTexts(TRANSLATIONS, DATE_FORMATS);

    private TestTexts() {
    }

    private static SettingsStore defaultSettings() {
        SettingsStore settings = mock(SettingsStore.class);
        when(settings.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        return settings;
    }
}
