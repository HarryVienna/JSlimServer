package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.input.DigitalInput;
import net.haraldkreuzer.jslimserver.core.input.LineIn;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.stereotype.Component;

/**
 * The button function modefunction_&lt;mode&gt;-&gt;&lt;function&gt;: a function of a named mode, also when it is
 * not the one shown (Perl: Slim::Buttons::Common 'modefunction' with %modeFunctions). The button maps use it for the
 * play button while the player is off ({@code [off] play.single = modefunction_off->play}) and for the input buttons
 * of the Transporter's remote, whose modes were plugins in Perl.
 */
@Component
public class ModeFunctions {

    /** Perl: the modes of the plugins DigitalInput and LineIn, as the button maps name them */
    static final String DIGITAL_INPUT = "Slim::Plugin::DigitalInput::Plugin";
    static final String LINE_IN = "Slim::Plugin::LineIn::Plugin";

    private final DigitalInput digitalInput;
    private final LineIn lineIn;

    public ModeFunctions(DigitalInput digitalInput, LineIn lineIn) {
        this.digitalInput = digitalInput;
        this.lineIn = lineIn;
    }

    /**
     * Runs the function of the argument &lt;mode&gt;-&gt;&lt;function&gt;. A screen's function runs if the screen is
     * on the player's stack, as the off screen is while the player is off. As in Perl, an unknown mode or function
     * does nothing; the button counts as handled.
     */
    public void run(Player player, String arg) {
        if (arg == null) return;
        int arrow = arg.indexOf("->");
        if (arrow < 0) return;
        String mode = arg.substring(0, arrow);
        String function = arg.substring(arrow + 2);
        switch (mode) {
            // Perl: DigitalInput getFunctions — updateDigitalInput
            case DIGITAL_INPUT -> DigitalInput.Input.of(function).ifPresent(input -> digitalInput.play(player, input));
            // Perl: LineIn getFunctions — updateLineIn
            case LINE_IN -> {
                if (function.equals("linein")) lineIn.play(player);
            }
            default -> ScreenStack.of(player).execute(mode, function);
        }
    }
}
