package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.queue.Playable;
import java.time.Duration;
import java.util.Optional;

/**
 * One screen on the stack of a player with a display (Perl: a mode of Slim::Buttons::Common —
 * addMode with its functions, setMode and leaveMode). A screen is an object of its player and keeps its own state.
 */
public interface Screen {

    /** How a screen comes to the top or leaves it (Perl: the method 'push' or 'pop') */
    enum Move { PUSH, POP }

    /**
     * What the second screen of the Transporter shows while this screen is on top (Perl: modeParam 'screen2'):
     * DEFAULT Now Playing, updated every second, if screen 2 shows text (Perl: no parameter); INHERIT what it showed
     * for the screen below ('inherit'); OWN the screen draws it itself (a name of its own, e.g. 'playlist')
     */
    enum Screen2 { DEFAULT, INHERIT, OWN }

    /** The name the button maps know it by, e.g. "INPUT.Choice" or "playlist" */
    String name();

    /** It is shown now: pushed, or the screen above it was popped (Perl: setMode) */
    default void entered(Move how) {
    }

    /** It is no longer shown: pushed under another one, or popped (Perl: leaveMode) */
    default void left(Move how) {
    }

    /**
     * Runs a button function, also one with an argument after "_" (Perl: getFunction); false if it is not one of this
     * screen's, then the common functions get it
     */
    boolean button(String function);

    /** Redraw at this interval while shown; zero for none (Perl: modeUpdateInterval) */
    default Duration updateInterval() {
        return Duration.ZERO;
    }

    /** What screen 2 of the Transporter shows while this screen is on top (Perl: modeParam 'screen2') */
    default Screen2 screen2() {
        return Screen2.DEFAULT;
    }

    /**
     * What it has selected that can be played or kept, e.g. saved as a preset (Perl: what favorites_add reads from
     * the mode); empty for a screen without one
     */
    default Optional<Playable> item() {
        return Optional.empty();
    }

    /** Draw it again (Perl: $client->update) */
    default void draw() {
    }

    /** No screen: handles no function */
    Screen NONE = new Screen() {
        @Override
        public String name() {
            return "none";
        }

        @Override
        public boolean button(String function) {
            return false;
        }
    };
}
