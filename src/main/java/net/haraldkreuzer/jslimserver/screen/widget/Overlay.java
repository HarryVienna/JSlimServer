package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;

/** What a list shows at the right of an entry (Perl: the second value of overlayRef) */
public sealed interface Overlay {

    /** No overlay */
    Overlay NONE = new Text(null);

    /** Some text, e.g. a value or an arrow */
    record Text(String text) implements Overlay {}

    /** Perl: checkBoxOverlay — for an entry that can be switched on and off */
    record Checkbox(boolean on) implements Overlay {}

    /** Perl: radioButtonOverlay — for the selected one of several entries */
    record Radio(boolean on) implements Overlay {}

    static Overlay text(String text) {
        return new Text(text);
    }

    static Overlay checkbox(boolean on) {
        return new Checkbox(on);
    }

    static Overlay radio(boolean on) {
        return new Radio(on);
    }

    /** The text to draw: graphic displays have symbols for the boxes, text displays brackets */
    default String render(Display display, boolean graphic) {
        return switch (this) {
            case Text t -> t.text();
            case Checkbox c -> graphic ? display.symbols(c.on() ? "filledsquare" : "square") : c.on() ? "[X]" : "[ ]";
            case Radio r -> graphic ? display.symbols(r.on() ? "filledcircle" : "circle") : r.on() ? "(O)" : "( )";
        };
    }
}
