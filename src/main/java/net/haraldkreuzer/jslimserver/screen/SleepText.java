package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;

/**
 * The sleep time as text, for the display and the popup of the controllers (Perl: Client::prettySleepTime): "Sleeping
 * in X minutes", or "at the end of the song" when the sleep time matches what is left of the song within a minute
 */
public final class SleepText {

    private SleepText() {
    }

    /** The text in the language of the translations; empty without a sleep timer */
    public static String of(Player player, Translations translations) {
        double sleepTime = player.sleepTime();
        if (sleepTime == 0) return "";
        double left = sleepTime - System.currentTimeMillis() / 1000.0;
        double duration = player.playback().map(p -> p.engine().playingSongDuration()).orElse(0.0);
        double remaining = duration > 0 ? player.playback().map(Playback::playingSongLeft).orElse(0.0) : 0;
        // check against remaining time to see if sleep time matches within a minute
        if ((int) (left / 60 + 0.5) == (int) (remaining / 60 + 0.5))
            return translations.text(player.profile(), "SLEEPING_AT_END_OF_SONG");
        return String.join(" ", translations.text(player.profile(), "SLEEPING_IN"), String.valueOf((int) (left / 60
                + 0.5)),
                translations.text(player.profile(), "MINUTES"));
    }
}
