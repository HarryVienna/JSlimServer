package net.haraldkreuzer.jslimserver.core.slimproto.display;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


public class SqueezeboxGDisplay extends GraphicsDisplay {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqueezeboxGDisplay.class);

    public static final int WIDTH  = 280;
    public static final int HEIGHT = 16;

    public SqueezeboxGDisplay(DisplayContext context) {
        super(context);
    }

    @Override public int getWidth()  { return WIDTH; }
    @Override public int getHeight() { return HEIGHT; }

    @Override
    public void render(Lines lines) {
        // Not planned: the Squeezebox 1 plays, its display is not drawn
    }

}
