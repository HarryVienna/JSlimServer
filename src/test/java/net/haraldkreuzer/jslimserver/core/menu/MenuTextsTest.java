package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The texts of the core's menus as the clients show them (Jive, the CLI, the displays of the players): translated like Perl's string(), whether or not the strings
 * are loaded in this test run (an unknown token reads as itself).
 */
class MenuTextsTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    @Test
    void literalsAndJoinedTextsReadAsTheyAre() {
        MenuText text = MenuText.join(MenuText.text("Java"), MenuText.token("COLON"), MenuText.text(" 25"));
        assertThat(TestTexts.MENU_TEXTS.render(text, TextForm.FULL)).isEqualTo("Java" + TEXTS.text("COLON") + " 25");
    }

    @Test
    void aTokenWithoutStringShowsItsFallback() {
        assertThat(TestTexts.MENU_TEXTS.render(MenuText.tokenOr("NO_SUCH_TOKEN_XYZ", "xyz"), TextForm.FULL))
                .isEqualTo("xyz");
        assertThat(TestTexts.MENU_TEXTS.render(MenuText.token("NO_SUCH_TOKEN_XYZ"), TextForm.FULL))
                .isEqualTo("NO_SUCH_TOKEN_XYZ");
    }

    @Test
    void theShortFormOnlyOnSmallScreensAndOnlyWhereItExists() {
        MenuText ip = MenuText.token("INFORMATION_SERVER_IP").shortened(MenuText.Short.SMALL_SCREENS);
        String shortForm = TEXTS.exists("INFORMATION_SERVER_IP_ABBR")
                ? TEXTS.text("INFORMATION_SERVER_IP_ABBR") : TEXTS.text("INFORMATION_SERVER_IP");
        assertThat(TestTexts.MENU_TEXTS.render(ip, TextForm.SMALL_SCREEN)).isEqualTo(shortForm);
        assertThat(TestTexts.MENU_TEXTS.render(ip, TextForm.FULL)).isEqualTo(TEXTS.text("INFORMATION_SERVER_IP"));

        MenuText noShortForm = MenuText.token("NO_SUCH_TOKEN_XYZ").shortened(MenuText.Short.ALWAYS);
        assertThat(TestTexts.MENU_TEXTS.render(noShortForm, TextForm.FULL)).isEqualTo("NO_SUCH_TOKEN_XYZ");
    }

    /** Perl: Slim::Display::Boom::string — a narrow display shows every token in its short form, if it has one */
    @Test
    void aNarrowDisplayShowsTheShortFormOfEveryToken() {
        assertThat(TestTexts.MENU_TEXTS.render(MenuText.token("REPEAT_ONE"), TextForm.SHORT))
                .isEqualTo(TestTexts.TRANSLATIONS.text("REPEAT_ONE_ABBR"));
        assertThat(TestTexts.MENU_TEXTS.render(MenuText.token("REPEAT_ONE"), TextForm.SMALL_SCREEN))
                .isEqualTo(TestTexts.TRANSLATIONS.text("REPEAT_ONE"));
        assertThat(TestTexts.MENU_TEXTS.render(MenuText.token("INFORMATION_SERVER_IP")
                .shortened(MenuText.Short.SMALL_SCREENS), TextForm.SHORT))
                .isEqualTo(TestTexts.TRANSLATIONS.text("INFORMATION_SERVER_IP_ABBR"));
        assertThat(TestTexts.MENU_TEXTS.render(MenuText.token("PLAYING"), TextForm.SHORT))
                .isEqualTo(TestTexts.TRANSLATIONS.text("PLAYING"));
        assertThat(TestTexts.TRANSLATIONS.text(TextForm.SHORT, "REPEAT_ONE")).isEqualTo("Repeat Song");
        assertThat(TestTexts.TRANSLATIONS.text(TextForm.FULL, "REPEAT_ONE")).isEqualTo("Repeat current song");
    }

    @Test
    void oneLineTurnsTheLineBreaksOfTheTranslationIntoSpaces() {
        assertThat(TestTexts.MENU_TEXTS.render(new MenuText.OneLine(MenuText.text("Delete\\nParty")), TextForm.FULL))
                .isEqualTo("Delete Party");
    }
}
