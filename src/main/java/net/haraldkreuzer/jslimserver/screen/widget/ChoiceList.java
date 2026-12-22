package net.haraldkreuzer.jslimserver.screen.widget;

import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Scroll;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A list to choose from on a player's display: a header, the selected entry, an overlay at the right of each, moving
 * with up and down, leaving with left and right (Perl: Slim::Buttons::Input::Choice and Input::List). Made by
 * {@link Widgets}; configured with its typed functions, then pushed on the player's screens.
 * <p>
 * What is not configured behaves like Perl: right bumps, left goes back, play/add/create_mix go as passback to the
 * screen below.
 */
public final class ChoiceList<T> implements Screen {

    private final Player player;
    private final String name;
    private final Buttons buttons;
    private final Supplier<PlayerSettings> settings;
    private final Scroll scroll = new Scroll();
    private final NumberScroll numberScroll;
    private final Translations translations;

    private List<T> items;
    private int index;

    private Supplier<String> header;
    private Function<T, String> label = item -> Objects.toString(item, null);
    private Function<T, String> headerOverlay = item -> null;
    private Function<T, Overlay> overlay = item -> Overlay.NONE;
    private BooleanSupplier count = () -> false;
    private boolean noWrap;
    private boolean blockPop;
    private boolean playButtons = true;
    private Predicate<T> initial;
    private String rememberKey;
    private Function<T, String> rememberId;
    private String parentMode;
    private Function<T, String> sortKey;
    private Function<T, Optional<Playable>> playable = item -> Optional.empty();

    private Consumer<T> onChange = item -> { };
    private Consumer<T> onRight;
    private BiConsumer<T, String> onExit;
    private BiConsumer<T, String> onPlay;
    private BiConsumer<T, String> onAdd;
    private BiConsumer<T, String> onCreateMix;

    ChoiceList(Player player, String name, List<T> items, Buttons buttons, Supplier<PlayerSettings> settings,
               NumberScroll numberScroll, Translations translations) {
        this.translations = translations;
        this.header = () -> translations.text(player.profile(), "SELECT_ITEM");
        this.player = player;
        this.name = name;
        this.items = copy(items);
        this.buttons = buttons;
        this.settings = settings;
        this.numberScroll = numberScroll;
    }

    // =================================================================================================================
    // Configuration — Perl: the mode params
    // =================================================================================================================

    /** Perl: header — evaluated at each drawing */
    public ChoiceList<T> header(Supplier<String> header) {
        this.header = header;
        return this;
    }

    /** Perl: name / externRef — the text of the selected entry */
    public ChoiceList<T> label(Function<T, String> label) {
        this.label = label;
        return this;
    }

    /** Perl: the first value of overlayRef — at the right of the header line */
    public ChoiceList<T> headerOverlay(Function<T, String> headerOverlay) {
        this.headerOverlay = headerOverlay;
        return this;
    }

    /** Perl: the second value of overlayRef — at the right of the entry */
    public ChoiceList<T> overlay(Function<T, Overlay> overlay) {
        this.overlay = overlay;
        return this;
    }

    /** Perl: headerAddCount — "n of N" in the header when the list comes in, or always (pref alwaysShowCount) */
    public ChoiceList<T> count() {
        return count(() -> true);
    }

    public ChoiceList<T> count(BooleanSupplier count) {
        this.count = count;
        return this;
    }

    /** Perl: noWrap — stop at the ends instead of wrapping around */
    public ChoiceList<T> noWrap(boolean noWrap) {
        this.noWrap = noWrap;
        return this;
    }

    /** Perl: blockPop — left does not go back */
    public ChoiceList<T> blockPop(boolean blockPop) {
        this.blockPop = blockPop;
        return this;
    }

    /** Perl Input::List has no play, add and create_mix of its own: the button maps pass them on */
    public ChoiceList<T> withoutPlayButtons() {
        this.playButtons = false;
        return this;
    }

    /** Perl: listIndex — the entry selected when the list comes in */
    public ChoiceList<T> index(int index) {
        this.index = index;
        return this;
    }

    /** Perl: initialValue — select the first entry that matches when the list is pushed */
    public ChoiceList<T> initial(Predicate<T> initial) {
        this.initial = initial;
        return this;
    }

    /**
     * Perl: modeName — the player remembers the entry under this name of the list, by the id of the entry, and selects
     * it again next time
     */
    public ChoiceList<T> remember(String key, Function<T, String> id) {
        this.rememberKey = key;
        this.rememberId = id;
        return this;
    }

    /** Perl: parentMode — the screen passback runs buttons in; default: the first screen below that is no INPUT.* */
    public ChoiceList<T> parentMode(String parentMode) {
        this.parentMode = parentMode;
        return this;
    }

    /**
     * Perl: isSorted with lookupRef / textkeyRef — the list is sorted by this text: a number key jumps to the first
     * entry with the key's letter instead of to a position
     */
    public ChoiceList<T> sorted(Function<T, String> key) {
        this.sortKey = key;
        return this;
    }

    /** What an entry is to play or keep, e.g. as a preset (Perl: the list entry favorites_add reads) */
    public ChoiceList<T> playable(Function<T, Optional<Playable>> playable) {
        this.playable = playable;
        return this;
    }

    /** Perl: onChange — after the selection moved */
    public ChoiceList<T> onChange(Consumer<T> onChange) {
        this.onChange = onChange;
        return this;
    }

    /** Perl: onRight */
    public ChoiceList<T> onRight(Consumer<T> onRight) {
        this.onRight = onRight;
        return this;
    }

    /** Perl: callback — all exits (right, left, …) go here instead; {@link #defaultExit} is Perl's own */
    public ChoiceList<T> onExit(BiConsumer<T, String> onExit) {
        this.onExit = onExit;
        return this;
    }

    /** Perl: onPlay — with the argument of the function (play_1 → "1") */
    public ChoiceList<T> onPlay(BiConsumer<T, String> onPlay) {
        this.onPlay = onPlay;
        return this;
    }

    /** Perl: onAdd */
    public ChoiceList<T> onAdd(BiConsumer<T, String> onAdd) {
        this.onAdd = onAdd;
        return this;
    }

    /** Perl: onCreateMix */
    public ChoiceList<T> onCreateMix(BiConsumer<T, String> onCreateMix) {
        this.onCreateMix = onCreateMix;
        return this;
    }

    /** The entries, e.g. changed while the list is shown (it is drawn at the next redraw) */
    public void items(List<T> items) {
        this.items = copy(items);
        if (index >= this.items.size()) index = Math.max(0, this.items.size() - 1);
    }

    /** A copy that keeps null entries (List.copyOf refuses them) */
    private static <T> List<T> copy(List<T> items) {
        return Collections.unmodifiableList(new ArrayList<>(items));
    }

    // =================================================================================================================
    // State
    // =================================================================================================================

    public List<T> items() {
        return items;
    }

    /** The position of the selected entry */
    public int index() {
        return index;
    }

    /** The selected entry; null for an empty list */
    public T selected() {
        return index < items.size() ? items.get(index) : null;
    }

    /** The screen passback runs buttons in */
    public String parentMode() {
        return parentMode;
    }

    // =================================================================================================================
    // Screen
    // =================================================================================================================

    @Override
    public String name() {
        return name;
    }

    /** Perl: setMode → init, then $client->lines; a pushed list selects its initial or remembered entry */
    @Override
    public void entered(Move how) {
        if (parentMode == null) parentMode = ScreenStack.of(player).callerBelow(this);
        if (how == Move.PUSH) selectInitial();
        if (index >= items.size()) index = Math.max(0, items.size() - 1);
        if (index < 0) index = 0;
        draw(true, how == Move.PUSH ? Transition.PUSH_LEFT : Transition.PUSH_RIGHT);
    }

    private void selectInitial() {
        int found = initial != null ? find(initial) : -1;
        if (found < 0 && rememberKey != null) {
            found = ScreenStack.of(player).remembered(rememberKey)
                    .map(remembered -> find(item -> remembered.equals(rememberId.apply(item)))).orElse(-1);
        }
        if (found >= 0) index = found;
    }

    private int find(Predicate<T> match) {
        for (int i = 0; i < items.size(); i++) {
            if (match.test(items.get(i))) return i;
        }
        return -1;
    }

    /** Perl: %functions of Input::Choice */
    @Override
    public boolean button(String function) {
        int underscore = function.indexOf('_');
        String base = underscore > 0 ? function.substring(0, underscore) : function;
        String arg = underscore > 0 ? function.substring(underscore + 1) : null;
        switch (function) {
            case "up" -> move(-1, function);
            case "down" -> move(1, function);
            // Perl: up_repeat and down_repeat reach 'up' and 'down' — no bump while repeating
            case "up_repeat" -> move(-1, function);
            case "down_repeat" -> move(1, function);
            case "passback" -> passback();
            default -> {
                switch (base) {
                    case "exit" -> exit(arg != null && !arg.isEmpty() ? arg : "exit");
                    case "numberScroll" -> {
                        if (arg == null || !arg.matches("[0-9]")) return false;
                        numberScroll(Integer.parseInt(arg));
                    }
                    case "play", "add", "create" -> {
                        if (!playButtons || base.equals("create") && !function.startsWith("create_mix")) return false;
                        play(function);
                    }
                    default -> {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    @Override
    public void draw() {
        draw(false, Transition.CUT);
    }

    @Override
    public Optional<Playable> item() {
        T item = selected();
        return item == null ? Optional.empty() : playable.apply(item);
    }

    /** Draw again, e.g. after a value shown in an overlay changed */
    public void redraw() {
        draw();
    }

    // =================================================================================================================
    // Moving — Perl: changePos
    // =================================================================================================================

    private void move(int dir, String function) {
        boolean repeating = function.contains("repeat");
        Display display = Display.of(player).orElse(null);
        if (noWrap && (index == 0 && dir < 0 || index >= items.size() - 1 && dir > 0)) {
            if (!repeating && display != null) bump(display, dir);
            return;
        }
        int old = index;
        index = scroll.scroll(dir, items.size(), index, IrState.of(player));
        onChange.accept(selected());
        if (items.size() < 2) {
            if (!repeating && display != null) bump(display, dir);
        } else if (index != old) {
            draw(true, dir < 0 ? Transition.PUSH_UP : Transition.PUSH_DOWN);
        }
        if (rememberKey != null && selected() != null) {
            ScreenStack.of(player).remember(rememberKey, rememberId.apply(selected()));
        }
    }

    /** Perl: 'numberScroll' of Input::Choice and Input::List — jump, onChange, draw */
    private void numberScroll(int digit) {
        index = numberScroll.index(digit, items.size(),
                sortKey == null ? null : i -> sortKey.apply(items.get(i)));
        onChange.accept(selected());
        if (rememberKey != null && selected() != null) {
            ScreenStack.of(player).remember(rememberKey, rememberId.apply(selected()));
        }
        draw(false, Transition.CUT);
    }

    private static void bump(Display display, int dir) {
        if (dir < 0) display.bumpUp();
        else display.bumpDown();
    }

    // =================================================================================================================
    // Leaving — Perl: exitInput, callCallback, passback
    // =================================================================================================================

    /** Perl: exitInput — the callback, else {@link #defaultExit} */
    public void exit(String exitType) {
        if (onExit != null) onExit.accept(selected(), exitType);
        else defaultExit(exitType);
    }

    /** Perl's own exit: right — onRight or bump; left — back (unless blockPop); else — pop */
    public void defaultExit(String exitType) {
        Display display = Display.of(player).orElse(null);
        switch (exitType) {
            case "right" -> {
                if (onRight != null) onRight.accept(selected());
                else if (display != null) display.bumpRight();
            }
            case "left" -> {
                if (blockPop) {
                    if (display != null) display.bumpLeft();
                } else {
                    ScreenStack.of(player).popRight();
                }
            }
            default -> ScreenStack.of(player).goBack();
        }
    }

    /** Perl: callCallback(onPlay|onAdd|onCreateMix, $functarg) — without one, passback */
    private void play(String function) {
        String kind = function.startsWith("create_mix") ? "create_mix" : function.startsWith("add") ? "add" : "play";
        String arg = function.length() > kind.length() + 1 ? function.substring(kind.length() + 1) : null;
        BiConsumer<T, String> callback = switch (kind) {
            case "create_mix" -> onCreateMix;
            case "add" -> onAdd;
            default -> onPlay;
        };
        if (callback != null) callback.accept(selected(), arg);
        else passback();
    }

    /** Perl: passback — the last button again, in the screen below */
    public void passback() {
        buttons.passback(player, parentMode);
    }

    // =================================================================================================================
    // Drawing — Perl: lines
    // =================================================================================================================

    /** Perl: lines($client, $args) — trans: the list comes in (shows the count) */
    private void draw(boolean trans, Transition transition) {
        Display display = Display.of(player).orElse(null);
        if (display == null) return;
        display.update(lines(display, trans, transition));
    }

    Lines lines(Display display, boolean trans, Transition transition) {
        T item = selected();
        String line1 = header.get();
        String line2 = items.isEmpty() ? translations.text(player.profile(), "EMPTY") : label.apply(item);
        String overlay1 = items.isEmpty() ? null : headerOverlay.apply(item);
        String overlay2 = items.isEmpty() ? null : overlay.apply(item).render(display,
                player.profile().display().graphic());

        // the count when the list comes in, or always if the player wants it
        if ((trans || settings.get().display().alwaysShowCount()) && count.getAsBoolean()) {
            overlay1 = (overlay1 != null ? overlay1 : "") + " " + (index + 1) + " "
                    + translations.text(player.profile(), "OF") + " "
                    + items.size();
        }
        return new Lines(truncated(display, line1), overlay1, line2, overlay2, transition);
    }

    /** A header too long for the display ends in "..." */
    private static String truncated(Display display, String line) {
        if (line == null) return null;
        int width = display.displayWidth();
        if (display.measureText(line, 1) <= width) return line;
        String trunc = "...";
        width -= display.measureText(trunc, 1);
        while (display.measureText(line, 1) > width && !line.isEmpty()) line = line.substring(0, line.length() - 1);
        return line + trunc;
    }
}
