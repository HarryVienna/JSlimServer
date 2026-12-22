package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Entering a text on a player's display, character by character: up and down run through the characters, a number
 * key through its letters, right takes the next character, the right arrow at the end finishes (Perl:
 * Slim::Buttons::Input::Text). Made by {@link Widgets}; configured, then pushed on the player's screens.
 * <p>
 * The text is a list of positions in the characters; the right arrow is the entry null of the characters.
 * What is not configured behaves like Perl: leaving it goes back.
 */
public final class TextInput implements Screen {

    // Perl: the default arrays for charsRef — null is the right arrow

    public static final List<String> UPPER_CHARS = chars(
            null,
            "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M",
            "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z",
            " ",
            ".", ",", "'", "?", "!", "@", "-", "_", "#", "$", "%", "^", "&",
            "(", ")", "{", "}", "[", "]", "\\", "|", ";", ":", "\"", "<", ">",
            "*", "=", "+", "`", "/",
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9");

    public static final List<String> BOTH_CHARS = chars(
            null,
            "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
            "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z",
            "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M",
            "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z",
            " ",
            ".", ",", "'", "?", "!", "@", "-", "_", "#", "$", "%", "^", "&",
            "(", ")", "{", "}", "[", "]", "\\", "|", ";", ":", "\"", "<", ">",
            "*", "=", "+", "`", "/",
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9");

    // Perl: the default arrays for numberLetterRef
    public static final List<List<String>> NUMBER_LETTERS_MIXED = List.of(
            List.of(" ", "0"),
            List.of(".", ",", "'", "?", "!", "@", "-", "1"),
            List.of("a", "b", "c", "A", "B", "C", "2"),
            List.of("d", "e", "f", "D", "E", "F", "3"),
            List.of("g", "h", "i", "G", "H", "I", "4"),
            List.of("j", "k", "l", "J", "K", "L", "5"),
            List.of("m", "n", "o", "M", "N", "O", "6"),
            List.of("p", "q", "r", "s", "P", "Q", "R", "S", "7"),
            List.of("t", "u", "v", "T", "U", "V", "8"),
            List.of("w", "x", "y", "z", "W", "X", "Y", "Z", "9"));

    public static final List<List<String>> NUMBER_LETTERS_UPPER = List.of(
            List.of(" ", "0"),
            List.of(".", ",", "'", "?", "!", "@", "-", "1"),
            List.of("A", "B", "C", "2"),
            List.of("D", "E", "F", "3"),
            List.of("G", "H", "I", "4"),
            List.of("J", "K", "L", "5"),
            List.of("M", "N", "O", "6"),
            List.of("P", "Q", "R", "S", "7"),
            List.of("T", "U", "V", "8"),
            List.of("W", "X", "Y", "Z", "9"));

    private static List<String> chars(String... chars) {
        return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(chars)));
    }

    private final Player player;
    private final String name;
    private final Buttons buttons;
    private final PlayerMailbox mailbox;
    private final Supplier<Duration> letterTimeout;
    private final Scroll scroll = new Scroll();

    private Supplier<String> header = () -> "Edit String:";
    private List<String> chars = UPPER_CHARS;
    private List<List<String>> numberLetters = NUMBER_LETTERS_MIXED;
    private String initialText = "";
    private BiConsumer<String, String> onExit;
    private String parentMode;

    /** Perl: arrayRef — the positions in chars of the text, the last one at the cursor (null: the right arrow) */
    private final List<Integer> positions = new ArrayList<>();
    /** Perl: charsInd — the position of each character */
    private final Map<String, Integer> charIndex = new HashMap<>();
    private boolean shown;

    /** Perl: $client->lastLetterDigit, lastLetterIndex, lastLetterTime — the number key cycling through its letters */
    private String letterDigit = "";
    private int letterIndex;
    private long letterTime;
    private ScheduledFuture<?> nextChar;

    TextInput(Player player, String name, Buttons buttons, PlayerMailbox mailbox, Supplier<Duration> letterTimeout) {
        this.player = player;
        this.name = name;
        this.buttons = buttons;
        this.mailbox = mailbox;
        this.letterTimeout = letterTimeout;
    }

    // =================================================================================================================
    // Configuration — Perl: the mode params
    // =================================================================================================================

    /** Perl: header (default 'Edit String:') */
    public TextInput header(Supplier<String> header) {
        this.header = header;
        return this;
    }

    /** Perl: charsRef — the characters up and down run through; null is the right arrow (finish) */
    public TextInput chars(List<String> chars) {
        this.chars = chars;
        return this;
    }

    /** Perl: numberLetterRef — the letters of each number key */
    public TextInput numberLetters(List<List<String>> numberLetters) {
        this.numberLetters = numberLetters;
        return this;
    }

    /** Perl: valueRef — the text to edit */
    public TextInput text(String text) {
        this.initialText = text != null ? text : "";
        return this;
    }

    /** Perl: callback — the exits go here with the text; {@link #defaultExit} is Perl's own */
    public TextInput onExit(BiConsumer<String, String> onExit) {
        this.onExit = onExit;
        return this;
    }

    /** Perl: parentMode — the screen passback runs buttons in; default: the first screen below that is no INPUT.* */
    public TextInput parentMode(String parentMode) {
        this.parentMode = parentMode;
        return this;
    }

    // =================================================================================================================
    // State
    // =================================================================================================================

    /** Perl: the string assembled from arrayRef — without the right arrow */
    public String text() {
        StringBuilder text = new StringBuilder();
        for (Integer position : positions) {
            String ch = chars.get(position(position));
            if (ch != null) text.append(ch);
        }
        return text.toString();
    }

    /** Perl: listIndex — the position in chars of the character at the cursor */
    private int index() {
        return position(positions.getLast());
    }

    public String parentMode() {
        return parentMode;
    }

    /** Perl: an undef position of arrayRef is position 0 (the right arrow) */
    private static int position(Integer position) {
        return position != null ? position : 0;
    }

    // =================================================================================================================
    // Screen
    // =================================================================================================================

    @Override
    public String name() {
        return name;
    }

    /** Perl: setMode — init only when pushed, then the lines */
    @Override
    public void entered(Move how) {
        if (how == Move.PUSH) init();
        shown = true;
        draw(how == Move.PUSH ? Transition.PUSH_LEFT : Transition.PUSH_RIGHT);
    }

    /** Perl: init — the positions of the text's characters; an empty text starts at the right arrow */
    private void init() {
        if (parentMode == null) parentMode = ScreenStack.of(player).callerBelow(this);
        charIndex.clear();
        for (int i = 0; i < chars.size(); i++) {
            // Perl: no warnings; $charsInd->{ $char } — undef (the right arrow) is the key ''
            charIndex.put(chars.get(i) != null ? chars.get(i) : "", i);
        }
        positions.clear();
        for (int i = 0; i < initialText.length(); i++) positions.add(charIndex.get(initialText.substring(i, i + 1)));
        // Perl: push @indexArray, $charsInd->{ undef } — the bareword is the key 'undef', so this pushes undef
        if (positions.isEmpty()) positions.add(null);
    }

    /**
     * The open letter is closed: it stays at the cursor, the next number key starts anew there (a timer firing while
     * hidden would move the cursor and the knob of another screen)
     */
    @Override
    public void left(Move how) {
        shown = false;
        cancelNextChar();
        letterDigit = "";
        letterTime = 0;
    }

    /** Perl: %functions of Input::Text */
    @Override
    public boolean button(String function) {
        int underscore = function.indexOf('_');
        String base = underscore > 0 ? function.substring(0, underscore) : function;
        String arg = underscore > 0 ? function.substring(underscore + 1) : null;
        switch (base) {
            case "up" -> changeChar(-1);
            case "down" -> changeChar(1);
            case "backspace" -> backspace();
            case "nextChar" -> {
                cancelNextChar();
                // reset the last letter time to reset the character cycling
                letterTime = 0;
                // the right arrow at the cursor finishes
                if (chars.get(index()) == null) exit("nextChar");
                else nextChar();
            }
            case "numberLetter" -> {
                if (arg == null || !arg.matches("[0-9]") || Integer.parseInt(arg) >= numberLetters.size()
                        || numberLetters.get(Integer.parseInt(arg)).isEmpty()) return false;
                numberLetter(arg);
            }
            case "letter" -> {
                cancelNextChar();
                Integer position = arg != null ? charIndex.get("space".equals(arg) ? " " : arg) : null;
                if (position != null) {
                    positions.set(positions.size() - 1, position);
                    nextChar();
                }
            }
            case "exit" -> {
                cancelNextChar();
                exit(arg != null && !arg.isEmpty() ? arg : "exit");
            }
            case "passback" -> buttons.passback(player, parentMode);
            default -> {
                // TODO Perl: 'knob' — changeChar by the knob position minus listIndex
                return false;
            }
        }
        return true;
    }

    @Override
    public void draw() {
        draw(Transition.CUT);
    }

    // =================================================================================================================
    // Perl: changeChar, nextChar, backspace, numberLetter
    // =================================================================================================================

    /** Perl: changeChar — the character at the cursor up or down */
    private void changeChar(int dir) {
        cancelNextChar();
        int position = scroll.scroll(dir, chars.size(), index(), IrState.of(player));
        positions.set(positions.size() - 1, position);
        draw();
    }

    /** Perl: nextChar — append the right arrow: the cursor moves on */
    private void nextChar() {
        positions.add(0);
        draw();
    }

    /** Perl: backspace — delete the character at the cursor, leaving at the first */
    private void backspace() {
        cancelNextChar();
        letterTime = 0;
        if (positions.size() <= 1) {
            exit("backspace");
            return;
        }
        positions.removeLast();
        draw();
    }

    /** Perl: the numberLetter function — the next letter of the key, or the next position for another key */
    private void numberLetter(String digit) {
        cancelNextChar();
        long now = System.currentTimeMillis();
        long timeout = letterTimeout.get().toMillis();
        // Perl: testSkipNextNumberLetter — a different key while the last letter is still open
        if (!digit.equals(letterDigit) && letterTime + timeout > now) nextChar();
        // Perl: numberLetter — the first letter for a new key or after the timeout, else the next one
        List<String> letters = numberLetters.get(Integer.parseInt(digit));
        letterIndex = !digit.equals(letterDigit) || letterTime + timeout < now ? 0 : (letterIndex + 1) % letters.size();
        letterDigit = digit;
        letterTime = now;
        Integer position = charIndex.get(letters.get(letterIndex));
        if (position == null) return;
        positions.set(positions.size() - 1, position);
        // a timer moves on automatically
        nextChar = mailbox.schedule(() -> {
            nextChar = null;
            nextChar();
        }, letterTimeout.get());
        draw();
    }

    private void cancelNextChar() {
        if (nextChar != null) nextChar.cancel(false);
        nextChar = null;
    }

    // =================================================================================================================
    // Leaving — Perl: exitInput
    // =================================================================================================================

    /** Perl: exitInput — the callback with the text, else back */
    public void exit(String exitType) {
        cancelNextChar();
        if (onExit != null) onExit.accept(text(), exitType);
        else defaultExit(exitType);
    }

    /** Perl's own exit: popMode — back to the screen below */
    public void defaultExit(String exitType) {
        ScreenStack.of(player).goBack();
    }

    // =================================================================================================================
    // Drawing — Perl: lines
    // =================================================================================================================

    private void draw(Transition transition) {
        if (!shown) return;
        Display.of(player).ifPresent(display -> display.update(lines(display, transition)));
    }

    /** Perl: lines — the text, the cursor before the last character (or the right arrow), cut on the left */
    Lines lines(Display display, Transition transition) {
        StringBuilder line2 = new StringBuilder();
        for (int i = 0; i <= positions.size() - 2; i++) {
            String ch = chars.get(position(positions.get(i)));
            if (ch != null) line2.append(ch);
        }
        line2.append(display.symbols("cursorpos"));
        String last = chars.get(index());
        line2.append(last != null ? last : display.symbols("rightarrow"));
        String text = line2.toString();
        while (!text.isEmpty() && display.measureText(text, 2) > display.displayWidth()) text = text.substring(1);
        return new Lines(header.get(), null, text, null, transition);
    }
}
