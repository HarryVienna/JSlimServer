package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.EnumSet;
import java.util.Set;

/**
 * A screensaver a player can choose (Perl: Slim::Buttons::Common::addSaver). Each is a Spring bean; the list of the
 * beans is the registry {@link ScreenSavers} reads. Savers of plugins come with the plugin API.
 */
public interface ScreenSaver {

    /** When it may be chosen (Perl: the type PLAY-IDLE-OFF-ALARM; the prefs screensaver, idlesaver, offsaver, alarmsaver) */
    enum Kind { PLAY, IDLE, OFF, ALARM }

    /** The value of the setting, e.g. "SCREENSAVER.datetime" */
    String id();

    /** The string token of its name, e.g. "SCREENSAVER_DATETIME" */
    String nameToken();

    Set<Kind> kinds();

    /** Whether the player may choose it (Perl: the valid code ref of addSaver) */
    default boolean validFor(Player player) {
        return true;
    }

    /** Whether it has a screen of its own; "nosaver" and "playlist" are choices without one */
    default boolean shows() {
        return true;
    }

    /**
     * Its screen with the name of the mode (Perl: addSaver adds the modes SCREENSAVER.x, IDLESAVER.x and OFF.x; the
     * button maps of screensaver, idlesaver and off apply to them)
     */
    default Screen screen(Player player, String name) {
        throw new UnsupportedOperationException(id() + " has no screen");
    }

    /** A choice without a screen of its own */
    static ScreenSaver choice(String id, String nameToken, Set<Kind> kinds) {
        Set<Kind> copy = Set.copyOf(kinds);
        return new ScreenSaver() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String nameToken() {
                return nameToken;
            }

            @Override
            public Set<Kind> kinds() {
                return copy;
            }

            @Override
            public boolean shows() {
                return false;
            }
        };
    }

    /** Perl: the type of addSaver without one — all kinds */
    Set<Kind> ALL = Set.copyOf(EnumSet.allOf(Kind.class));
}
