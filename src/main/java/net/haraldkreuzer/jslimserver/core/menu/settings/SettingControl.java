package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.menu.MenuText;

import java.util.List;

/** How a setting is changed: one of its options is chosen, or its value moves in a range */
public sealed interface SettingControl {

    /**
     * Choose one of the options (Perl: INPUT.Choice with a pref — the radio button on the chosen one).
     *
     * @param chosen  the index of the option in effect; -1: none of them
     * @param preview the setting follows the option under the cursor until one is chosen (Perl: TEXTSIZE — the font
     *                is tried while scrolling, right chooses it, left keeps the chosen one)
     */
    record Choice(List<Option> options, int chosen, boolean preview) implements SettingControl {
        public Choice {
            options = List.copyOf(options);
        }
    }

    /**
     * An option of a {@link Choice}: its value as the setting holds it, as text (a brightness level, the id of a
     * screensaver; its position where the setting holds a position), and its name
     */
    record Option(String value, MenuText text) {
    }

    /**
     * Move a value in a range (Perl: INPUT.Bar), one step per button press.
     *
     * @param mid    the middle of the bar (Perl: mid)
     * @param cursor a mark on the bar, null: none
     * @param shown  how the value is shown after the title
     */
    record Range(int min, int max, int mid, Integer cursor, int value, Shown shown) implements SettingControl {
    }

    /** Switch it on or off (Perl: a checkbox) */
    record Switch(boolean on) implements SettingControl {
    }

    /** How a {@link Range} shows its value after the title */
    enum Shown {
        /** " (n)" — the value itself (Perl: headerValue unscaled with midIsZero, mid 0) */
        VALUE,
        /** " (n%)" (Perl: the pitch — headerValueUnit %, midIsZero 0) */
        PERCENT,
        /** the volume as the player shows it: the value, dB on a Transporter, "Muted" (Perl: volumeString) */
        VOLUME
    }
}
