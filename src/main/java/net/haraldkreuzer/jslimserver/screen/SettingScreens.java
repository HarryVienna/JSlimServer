package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.i18n.TextForm;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.menu.HomeEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuTexts;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu;
import net.haraldkreuzer.jslimserver.core.menu.settings.SettingControl;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.plugin.Plugins;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.Slider;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.IntStream;

/**
 * The screen of one setting on a player's display (Perl: the INPUT.Choice and INPUT.Bar leaves of
 * Slim::Buttons::Settings): a list of the options with the radio button on the chosen one — right, play and add choose
 * the one under the cursor, left goes back — or a bar that changes the value with each step. What the setting offers
 * and what a change does comes from {@link PlayerSettingsMenu}.
 */
@Component
public class SettingScreens {

    /** The names the button maps know the screens by */
    private static final String LIST = "INPUT.Choice";
    private static final String BAR = "INPUT.Bar";
    /** a plugin's choice is a list, not a choice of the settings (Perl: INPUT.List) */
    private static final String PLUGIN_LIST = "INPUT.List";

    private final Widgets widgets;
    private final PlayerSettingsMenu settingsMenu;
    private final MenuTexts menuTexts;
    private final Translations translations;
    private final Players players;
    private final Plugins plugins;

    public SettingScreens(Widgets widgets, PlayerSettingsMenu settingsMenu, MenuTexts menuTexts,
                          Translations translations, Players players, Plugins plugins) {
        this.plugins = plugins;
        this.translations = translations;
        this.menuTexts = menuTexts;
        this.widgets = widgets;
        this.settingsMenu = settingsMenu;
        this.players = players;
    }

    /**
     * Perl: Boom::lineInOutStatus pushModeLeft INPUT.Choice Slim::Buttons::Settings::analogOutMenu — the first cable in
     * the line out: the choice of its mode on the display.
     * TODO Perl: the push to the left (the pushLeft animation, as everywhere in core.screen)
     */
    @EventListener
    public void on(PlayerEvent.LineOutFirstPlugged event) {
        players.connected(event.playerId()).filter(player -> Display.of(player).isPresent())
                .ifPresent(player -> ScreenStack.of(player).push(screen(player, PlayerSetting.ANALOG_OUT)));
    }

    /** The screen of the setting, as it is now */
    public Screen screen(Player player, PlayerSetting setting) {
        return switch (settingsMenu.control(player, setting)) {
            case SettingControl.Choice choice -> choice(player, setting, choice);
            case SettingControl.Range range -> bar(player, setting, range);
            case SettingControl.Switch s -> toggle(player, setting);
        };
    }

    /**
     * Perl: the setMode of a plugin's settings (e.g. AudioScrobbler) — INPUT.List with the header and the count, the
     * option in effect selected at first and marked with the radio button; right chooses the one under the cursor (its
     * action), left goes back
     */
    public Screen choice(Player player, HomeEntry.Choice choice) {
        String header = menuTexts.render(choice.title(), TextForm.of(player.profile()));
        List<HomeEntry.Option> options = choice.options();
        int[] chosen = {IntStream.range(0, options.size()).filter(i -> options.get(i).chosen()).findFirst().orElse(-1)};
        List<Integer> indexes = IntStream.range(0, options.size()).boxed().toList();
        ChoiceList<Integer> list = widgets.choiceList(player, PLUGIN_LIST, indexes)
                .header(() -> header)
                .label(i -> menuTexts.render(options.get(i).title(), TextForm.of(player.profile())))
                .overlay(i -> Overlay.radio(i == chosen[0]))
                .count()
                .index(Math.max(chosen[0], 0));
        return list.onRight(i -> {
            if (i == null || i == chosen[0]) return;
            HomeEntry.Option option = options.get(i);
            plugins.run(player.id(), option.plugin(), option.action(), option.params());
            chosen[0] = i;
            list.redraw();
        });
    }

    /** Perl: an INPUT.Choice with one item — the check box; right, play and add switch it */
    private Screen toggle(Player player, PlayerSetting setting) {
        String title = menuTexts.render(setting.title(), TextForm.of(player.profile()));
        ChoiceList<String> list = widgets.choiceList(player, LIST, List.of(title))
                .header(() -> title)
                .label(text -> text)
                .overlay(text -> Overlay.checkbox(on(player, setting)));
        Runnable flip = () -> {
            settingsMenu.turn(player, setting, !on(player, setting));
            list.redraw();
        };
        return list.onRight(text -> flip.run())
                .onPlay((text, arg) -> flip.run())
                .onAdd((text, arg) -> flip.run());
    }

    private boolean on(Player player, PlayerSetting setting) {
        return settingsMenu.control(player, setting) instanceof SettingControl.Switch s && s.on();
    }

    /**
     * Perl: INPUT.Choice with a pref — header with the count, the option in effect selected at first and marked with
     * the radio button (a single option with the check box); right, play and add choose
     */
    private Screen choice(Player player, PlayerSetting setting, SettingControl.Choice first) {
        String header = menuTexts.render(setting.title(), TextForm.of(player.profile()));
        List<MenuText> options = first.options().stream().map(SettingControl.Option::text).toList();
        List<Integer> indexes = IntStream.range(0, options.size()).boxed().toList();
        // Perl TEXTSIZE: the font under the cursor is tried, the chosen one (settextsize) is kept when leaving
        int[] kept = {first.chosen()};
        ChoiceList<Integer> list = widgets.choiceList(player, LIST, indexes)
                .header(() -> header)
                .label(i -> menuTexts.render(options.get(i), TextForm.of(player.profile())))
                .count()
                .index(Math.max(first.chosen(), 0));
        list.overlay(i -> {
            int chosen = first.preview() ? kept[0] : chosen(player, setting);
            return options.size() == 1 ? Overlay.checkbox(i == chosen) : Overlay.radio(i == chosen);
        });
        if (first.preview()) {
            list.onChange(i -> settingsMenu.choose(player, setting, i));
            list.onExit((i, exitType) -> {
                switch (exitType) {
                    case "right" -> {
                        kept[0] = i;
                        list.redraw();
                    }
                    case "left" -> {
                        settingsMenu.choose(player, setting, kept[0]);
                        ScreenStack.of(player).popRight();
                    }
                    default -> list.defaultExit(exitType);
                }
            });
            list.onPlay((i, arg) -> kept[0] = i).onAdd((i, arg) -> kept[0] = i);
            return list;
        }
        return list.onRight(i -> choose(player, list, setting, i))
                .onPlay((i, arg) -> choose(player, list, setting, i))
                .onAdd((i, arg) -> choose(player, list, setting, i));
    }

    private int chosen(Player player, PlayerSetting setting) {
        return settingsMenu.control(player, setting) instanceof SettingControl.Choice c ? c.chosen() : -1;
    }

    private void choose(Player player, ChoiceList<Integer> list, PlayerSetting setting, Integer index) {
        if (index == null) return;
        settingsMenu.choose(player, setting, index);
        // Perl: updateVisualMode — screen 2 follows the visualizer
        if (setting == PlayerSetting.VISUALIZER) ScreenStack.of(player).updateScreen2Mode();
        list.redraw();
    }

    /**
     * Perl: INPUT.Bar with the value after the header (headerValue), one step per press (increment 1), onChange with
     * the step; right bumps, left goes back
     */
    private Screen bar(Player player, PlayerSetting setting, SettingControl.Range range) {
        String title = menuTexts.render(setting.title(), TextForm.of(player.profile()));
        Slider slider = widgets.slider(player, BAR)
                .range(range::min, range::max, range::mid, 1)
                .value(range.value())
                .cursor(range.cursor() != null ? range.cursor().doubleValue() : null)
                .header(value -> title + shown(player, range, value));
        return slider.onChange(change -> {
            int steps = (int) Math.round(change.amount());
            settingsMenu.slide(player, setting, change.up() ? steps : -steps);
        });
    }

    /** Perl: unscaledValue, volumeString — " (n)", " (n%)" or the volume as the player shows it */
    private String shown(Player player, SettingControl.Range range, double value) {
        return switch (range.shown()) {
            case VOLUME -> VolumeScreen.volumeText(player, value, translations);
            case VALUE -> " (" + rounded(value - range.mid()) + ")";
            case PERCENT -> " (" + rounded(value) + "%)";
        };
    }

    /** Perl: $value > 0 ? int($value + 0.5) : int($value) */
    private static long rounded(double value) {
        return value > 0 ? (long) (value + 0.5) : (long) value;
    }
}
