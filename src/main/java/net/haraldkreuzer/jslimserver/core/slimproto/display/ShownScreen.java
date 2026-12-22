package net.haraldkreuzer.jslimserver.core.slimproto.display;

/**
 * The screen a display shows, as the display needs it (Perl: Slim::Buttons::Common::mode, $client->update): its name
 * and drawing it again. Given to the display when the player connects; the screens of the core implement it.
 */
public interface ShownScreen {

    /** Before the player's screens are given: no screen, nothing to draw */
    ShownScreen NONE = new ShownScreen() {
        @Override
        public String mode() {
            return null;
        }

        @Override
        public void refresh() {
        }
    };

    /** The name of the screen shown; null for none */
    String mode();

    /** Draw the screen shown again */
    void refresh();
}
