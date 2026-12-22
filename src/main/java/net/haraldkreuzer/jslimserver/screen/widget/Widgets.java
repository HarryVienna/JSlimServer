package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.i18n.DateFormats;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Makes the widgets of a player's screens (Perl: the INPUT.* modes of Slim::Buttons::Input), with the services they
 * need. A screen configures the widget and pushes it on {@code ScreenStack.of(player)}.
 */
@Component
public class Widgets {

    private final Buttons buttons;
    private final PlayerSettingsService settings;
    private final PlayerMailboxes mailboxes;
    private final SettingsStore serverSettings;
    private final Translations translations;
    private final DateFormats dateFormats;

    public Widgets(Buttons buttons, PlayerSettingsService settings, PlayerMailboxes mailboxes,
                   SettingsStore serverSettings, Translations translations, DateFormats dateFormats) {
        this.translations = translations;
        this.dateFormats = dateFormats;
        this.buttons = buttons;
        this.settings = settings;
        this.mailboxes = mailboxes;
        this.serverSettings = serverSettings;
    }

    /**
     * A list to choose from (Perl: INPUT.Choice; INPUT.List for the home menu and its submenus)
     *
     * @param name the name the button maps know it by, e.g. "INPUT.Choice"
     */
    public <T> ChoiceList<T> choiceList(Player player, String name, List<T> items) {
        return new ChoiceList<>(player, name, items, buttons, () -> settings.get(PlayerSettings.AREA, player.id()),
                new NumberScroll(() -> serverSettings.get(ServerSettings.AREA).text().messageDuration()), translations);
    }

    /**
     * A slider bar (Perl: INPUT.Bar; INPUT.Volume for the volume)
     *
     * @param name the name the button maps know it by, e.g. "INPUT.Bar"
     */
    public Slider slider(Player player, String name) {
        return new Slider(player, name, buttons, mailboxes.of(player.id()));
    }

    /**
     * Entering a time of day (Perl: INPUT.Time); a number key waits for its second digit as long as a message is
     * shown (Perl: displaytexttimeout)
     */
    public TimeInput timeInput(Player player, String name) {
        return new TimeInput(player, name, buttons, mailboxes.of(player.id()),
                () -> serverSettings.get(ServerSettings.AREA).text().messageDuration(), dateFormats);
    }

    /**
     * Entering a text (Perl: INPUT.Text); a number key cycles through its letters as long as a message is shown
     * (Perl: displaytexttimeout)
     */
    public TextInput textInput(Player player, String name) {
        return new TextInput(player, name, buttons, mailboxes.of(player.id()),
                () -> serverSettings.get(ServerSettings.AREA).text().messageDuration());
    }
}
