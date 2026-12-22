package net.haraldkreuzer.jslimserver.core.menu;

import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.springframework.stereotype.Component;

/**
 * The texts of the core's menus as the clients show them (Jive, the CLI, the displays of the players): translated (in
 * the language of the server, like Perl's string()), in the short form the reader wants (SqueezePlay in menu mode, a
 * narrow display), dates in the format of the server settings.
 */
@Component
public class MenuTexts {

    private final Translations translations;
    private final DateFormats dateFormats;

    public MenuTexts(Translations translations, DateFormats dateFormats) {
        this.translations = translations;
        this.dateFormats = dateFormats;
    }

    public String render(MenuText text, TextForm form) {
        return switch (text) {
            case MenuText.Token t -> token(t, form);
            case MenuText.Literal l -> l.text();
            case MenuText.Joined j -> {
                StringBuilder joined = new StringBuilder();
                for (MenuText part : j.parts()) joined.append(render(part, form));
                yield joined.toString();
            }
            // Perl: buildModificationTime — longDateF and timeF of the server's formats
            case MenuText.DateAndTime d -> String.join(", ", dateFormats.longDate(d.epochSecond(), null),
                    dateFormats.time(d.epochSecond(), null, false));
            case MenuText.OneLine o -> render(o.text(), form).replace("\\n", " ");
        };
    }

    /**
     * The short form (TOKEN_ABBR) where the token or the reader wants it: a token that is always short, one short on
     * small screens in menu mode, every token on a narrow display (Perl: Slim::Display::Boom::string)
     */
    private String token(MenuText.Token t, TextForm form) {
        if (t.fallback() != null && !translations.exists(t.key())) return t.fallback();
        boolean wantShort = form == TextForm.SHORT || t.shortForm() == MenuText.Short.ALWAYS
                || t.shortForm() == MenuText.Short.SMALL_SCREENS && form == TextForm.SMALL_SCREEN;
        String key = t.key();
        if (wantShort && translations.exists(key + "_ABBR")) key = key + "_ABBR";
        return translations.text(key, t.args().toArray());
    }
}
