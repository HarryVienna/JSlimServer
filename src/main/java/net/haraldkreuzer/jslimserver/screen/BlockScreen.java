package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayBlocker;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.ScreenFonts;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Feedback while a long operation runs, e.g. a feed loading or a firmware update (Perl: Slim::Buttons::Block, the
 * 'block' mode, $client->block and unblock): a message, after a moment with a turning sign at the right of the first
 * line. Like Perl the mode has no functions of its own, so the common functions still answer.
 * <p>
 * The sign: on a graphic display the characters of the font blockanimateSB2.1 (the 32 rows high displays) or
 * blockanimateSBG.1 one after the other; without the font the characters | / - \.
 */
@Component
public class BlockScreen implements DisplayBlocker {

    /** The name the button maps and the screensaver know the mode by */
    public static final String NAME = "block";

    /** Perl: $ticklength — seconds per step of the animation */
    private static final Duration TICK = Duration.ofMillis(200);
    /** Perl: $tickdelay — drawings before the animation appears */
    private static final int TICK_DELAY = 1;
    /** Perl: @tickchars */
    private static final String[] TICK_CHARS = {"|", "/", "-", "\\"};

    private final ScreenSavers screenSavers;

    public BlockScreen(ScreenSavers screenSavers) {
        this.screenSavers = screenSavers;
    }

    /**
     * Perl: block($client, $parts, $blockName, $static) — push the block screen with the parts; without parts the
     * display's current lines stay; static: no animation
     */
    public void block(Player player, Lines parts, String name, boolean fixed) {
        Lines shown = parts != null ? parts : Display.of(player).map(Display::curLines).orElse(null);
        ScreenStack.of(player).push(new Blocked(player, shown, name, fixed));
    }

    /**
     * Perl: unblock — wake the screensaver; if the block screen is shown, back to the screen below without entering
     * it again (Perl: popMode does not run the setMode of the mode below block); it is drawn again only if the block
     * screen had drawn itself (Perl: exitMode, block.updatedscreen)
     */
    public void unblock(Player player) {
        screenSavers.wakeup(player, null);
        if (!(ScreenStack.of(player).top().orElse(null) instanceof Blocked blocked)) return;
        ScreenStack.of(player).leave();
        if (blocked.drawn) ScreenStack.of(player).top().ifPresent(Screen::draw);
    }

    /** The name a block was given (Perl: modeParam 'block.name'); empty if no block screen is shown */
    public Optional<String> blockName(Player player) {
        return ScreenStack.of(player).top().filter(Blocked.class::isInstance).map(screen -> ((Blocked) screen).name);
    }

    private static final class Blocked implements Screen {

        private final Player player;
        private final Lines parts;
        private final String name;
        private final boolean fixed;
        private int ticks;
        /** Perl: the parts with the font of the animation, once it has started */
        private Lines animated;
        /** Perl: chars — the characters of the animation font after the first; 0 without the font */
        private int chars;
        /** Perl: pos — the character shown last */
        private int pos;
        /** Perl: block.updatedscreen — its lines were drawn */
        private boolean drawn;

        Blocked(Player player, Lines parts, String name, boolean fixed) {
            this.player = player;
            this.parts = parts;
            this.name = name;
            this.fixed = fixed;
        }

        @Override
        public String name() {
            return NAME;
        }

        /** A static block shows when the display is updated (Perl: pushMode draws nothing, a static block has no ticks) */
        @Override
        public void entered(Move how) {
            if (!fixed) draw();
        }

        /** Perl: modeUpdateInterval $ticklength, unless static */
        @Override
        public Duration updateInterval() {
            return fixed ? Duration.ZERO : TICK;
        }

        /** Perl: modeParam('screen2', 'inherit') */
        @Override
        public Screen2 screen2() {
            return Screen2.INHERIT;
        }

        /** Perl: %functions is empty — the common functions answer */
        @Override
        public boolean button(String function) {
            return false;
        }

        /** Perl: lines — the parts, after the first drawing with the turning sign at the right of line 1 */
        @Override
        public void draw() {
            if (parts == null) return;
            Lines lines = parts;
            if (!fixed) {
                if (ticks < TICK_DELAY) {
                    ticks++;
                } else {
                    lines = nextSign();
                }
            }
            Lines shown = lines;
            drawn = true;
            Display.of(player).ifPresent(display -> display.update(shown));
        }

        private Lines nextSign() {
            if (animated == null) startAnimation();
            if (chars > 0) {
                pos = (pos + 1) % chars;
                return animated.toBuilder().overlay0(Character.toString(pos + 1)).build();
            }
            int tick = (int) (System.currentTimeMillis() / TICK.toMillis() % TICK_CHARS.length);
            return animated.toBuilder().overlay0(TICK_CHARS[tick]).build();
        }

        /**
         * Perl: create state for graphics animation — the overlay of line 1 in the animation font of the display
         * model: a family of the parts becomes the fonts of its parts first; without fonts of their own and with one
         * line per screen the overlay of line 2 goes, so the sign is seen
         */
        private void startAnimation() {
            animated = parts;
            pos = -1;
            Display display = Display.of(player).orElse(null);
            if (display == null) return;
            String vfd = display.vfdmodel();
            // Perl: vfdmodel =~ /graphic-\d+x32/ — the 32 rows high displays
            boolean tall = display.displayHeight() == 32;
            String font = "blockanimate" + (tall ? "SB2" : "SBG") + ".1";
            int count = display.fontChars(font);
            // not a graphic display, or the font is missing: the turning characters
            if (count <= 1) return;
            chars = count - 1;

            Lines.Builder lines = parts.toBuilder();
            ScreenFonts.Parts fonts;
            if (parts.fonts.get(vfd) instanceof ScreenFonts.Family family) {
                // Perl: renderCache maxLine — 3 lines on the 32 rows high displays, 2 on the 280x16
                fonts = family.parts(tall ? 3 : 2);
            } else if (parts.fonts.get(vfd) instanceof ScreenFonts.Parts own) {
                fonts = own;
            } else {
                fonts = new ScreenFonts.Parts(null, null, null);
                if (display.linesPerScreen() == 1) lines.overlay1(null);
            }
            Map<String, ScreenFonts> all = new HashMap<>(parts.fonts);
            all.put(vfd, fonts.withOverlay(0, font));
            animated = lines.fonts(all).build();
        }
    }
}
