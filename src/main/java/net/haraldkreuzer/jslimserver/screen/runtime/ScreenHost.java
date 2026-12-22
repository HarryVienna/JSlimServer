package net.haraldkreuzer.jslimserver.screen.runtime;

import java.util.Optional;

/**
 * The screens of a player as the display and the buttons see them: which screen is shown,
 * running a button function in it, a redraw. Answered by the player's {@link ScreenStack}.
 */
public interface ScreenHost {

    /** No screens (yet): no mode, no function, nothing to redraw */
    ScreenHost NONE = new ScreenHost() {
        @Override
        public String mode() {
            return null;
        }

        @Override
        public Optional<String> callerMode() {
            return Optional.empty();
        }

        @Override
        public boolean execute(String mode, String function) {
            return false;
        }

        @Override
        public void refresh() {
        }
    };

    /** The name of the screen shown (Perl: Slim::Buttons::Common::mode) */
    String mode();

    /** The screen below the one shown, which an INPUT.* widget was opened from (Perl: $client->modeStack->[-2]) */
    Optional<String> callerMode();

    /**
     * Runs the button function in the screen of that mode (Perl: Slim::Hardware::IR executeButton — getFunction, a
     * function with an argument after "_"); false if it has none
     */
    boolean execute(String mode, String function);

    /** Draw the screen shown again (Perl: $client->update) */
    void refresh();
}
