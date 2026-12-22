package net.haraldkreuzer.jslimserver.core.slimproto.display;

import lombok.Getter;
import lombok.Setter;

/**
 * The text display of the Squeezebox 1 (two lines of 40 characters). Not planned: it keeps the
 * lines, nothing goes to the device.
 */
@Getter
@Setter
public class TextDisplay extends Display {


    public TextDisplay(DisplayContext context) {
        super(context);
    }
}
