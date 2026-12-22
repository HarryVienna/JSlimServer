package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;

/**
 * What the second screen of the Transporter shows by itself (Perl: $client->lines2periodic and the condition of
 * Slim::Buttons::Common for 'periodic'): given to the player's {@link ScreenStack} by {@link NowPlaying}.
 */
public interface Screen2Source {

    /** Perl: $client->display->showExtendedText() && $client->power() — screen 2 shows text */
    boolean showsText();

    /** Perl: lines2periodic — Now Playing on screen 2 (currentSongLines with screen2 => 1) */
    Lines lines();

    /** A player without its source yet: screen 2 shows nothing by itself */
    Screen2Source NONE = new Screen2Source() {
        @Override
        public boolean showsText() {
            return false;
        }

        @Override
        public Lines lines() {
            return Lines.empty();
        }
    };
}
