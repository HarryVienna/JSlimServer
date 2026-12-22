package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.library.scan.LibraryScanner;
import net.haraldkreuzer.jslimserver.core.library.scan.ScanProgress;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.menu.settings.RescanMenu;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.TimeInput;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Settings > Rescan Music Library on a player's display (Perl: Slim::Plugin::Rescan setMode, rescanExitHandler,
 * settingsExitHandler, getFunctions, the mode scanProgress — the plugin is a part of the core here): the rescan
 * settings of the core ({@link RescanMenu}) — the rescan now as "press PLAY to rescan" — and the progress of the
 * scan.
 * <p>
 * TODO Perl: the display is blocked until the first progress row exists ($client->block in setProgressMode); the
 * screensaver is held off while the progress is shown (setLastIRTime).
 */
@Component
public class RescanScreens {

    /** The names the button maps know the screens by */
    private static final String LIST = "INPUT.List";
    private static final String CHOICE = "INPUT.Choice";
    private static final String TIME = "INPUT.Time";
    /** Perl: modeUpdateInterval 1, progressUpdate every second */
    private static final Duration UPDATE = Duration.ofSeconds(1);

    /**
     * An item of the list (Perl: $browseMenuChoices): an entry of the rescan settings, or — on the display only — the
     * progress of the last scan
     */
    private sealed interface Item {
        record Of(RescanMenu.Entry entry) implements Item {}

        record ViewProgress() implements Item {}
    }

    private final Widgets widgets;
    private final RescanMenu rescanMenu;
    private final LibraryScanner scanner;
    private final PlayerMailboxes mailboxes;
    private final Translations translations;

    public RescanScreens(Widgets widgets, RescanMenu rescanMenu, LibraryScanner scanner, PlayerMailboxes mailboxes,
                         Translations translations) {
        this.widgets = widgets;
        this.rescanMenu = rescanMenu;
        this.scanner = scanner;
        this.mailboxes = mailboxes;
        this.translations = translations;
    }

    /** Perl: setMode — the progress while a scan runs, else the list */
    public Screen screen(Player player) {
        List<RescanMenu.Entry> entries = rescanMenu.entries();
        if (entries.contains(new RescanMenu.Entry.RescanNow(true))) return progress(player);
        // Perl: INPUT.List, whose play goes back to the plugin's mode and its play function; here the list's own
        // play (INPUT.Choice: play.single → play) does what that function does
        ChoiceList<Item> list = widgets.choiceList(player, CHOICE, items(entries))
                .header(() -> translations.text(player.profile(), "RESCAN_MUSIC_LIBRARY"))
                .count()
                .label(item -> label(player, item))
                .overlay(item -> overlay(player, item));
        list.onExit((item, exitType) -> exit(player, list, item, exitType));
        list.onPlay((item, arg) -> play(player, item));
        return list;
    }

    /** The entries of the rescan settings; Perl: the progress of the last scan can be viewed */
    private List<Item> items(List<RescanMenu.Entry> entries) {
        List<Item> items = new ArrayList<>(entries.stream().<Item>map(Item.Of::new).toList());
        if (!scanner.progress().steps().isEmpty()) items.add(new Item.ViewProgress());
        return items;
    }

    /** Perl: externRef — the timer shows ON while it is on */
    private String label(Player player, Item item) {
        return translations.text(player.profile(), switch (item) {
            case Item.Of(RescanMenu.Entry.Time _) -> "RESCAN_TIMER_SET";
            case Item.Of(RescanMenu.Entry.Scheduled scheduled) ->
                    scheduled.on() ? "RESCAN_TIMER_ON" : "RESCAN_TIMER_OFF";
            case Item.Of(RescanMenu.Entry.Types _) -> "RESCAN_TIMER_TYPE";
            case Item.Of(RescanMenu.Entry.RescanNow _) -> "RESCAN_PRESS_PLAY";
            case Item.ViewProgress _ -> "SETUP_VIEW_NOT_SCANNING";
        });
    }

    /** Perl: overlayRef — the box of the timer, the arrow on the others, nothing on "press PLAY" */
    private Overlay overlay(Player player, Item item) {
        return switch (item) {
            case Item.Of(RescanMenu.Entry.Scheduled scheduled) -> Overlay.checkbox(scheduled.on());
            case Item.Of(RescanMenu.Entry.RescanNow _) -> Overlay.NONE;
            default -> Overlay.text(Display.of(player).map(display -> display.symbols("rightarrow")).orElse(null));
        };
    }

    /** Perl: rescanExitHandler — left back, right into the entry */
    private void exit(Player player, ChoiceList<Item> list, Item item, String exitType) {
        switch (exitType.toUpperCase(Locale.ROOT)) {
            case "LEFT" -> ScreenStack.of(player).popRight();
            case "RIGHT" -> {
                if (item == null) return;
                switch (item) {
                    case Item.Of(RescanMenu.Entry.Time time) -> ScreenStack.of(player).push(time(player, time.time()));
                    case Item.Of(RescanMenu.Entry.Scheduled scheduled) -> {
                        rescanMenu.setScheduled(!scheduled.on());
                        list.items(items(rescanMenu.entries()));
                        list.redraw();
                    }
                    case Item.Of(RescanMenu.Entry.Types _) -> ScreenStack.of(player).push(types(player));
                    case Item.Of(RescanMenu.Entry.RescanNow _) -> Display.of(player).ifPresent(Display::bumpRight);
                    case Item.ViewProgress _ -> ScreenStack.of(player).push(progress(player));
                }
            }
            default -> ScreenStack.of(player).goBack();
        }
    }

    /** Perl: getFunctions play — on "press PLAY": the scan, the message, the progress; else a bump */
    private void play(Player player, Item item) {
        if (!(item instanceof Item.Of(RescanMenu.Entry.RescanNow _))) {
            Display.of(player).ifPresent(Display::bumpRight);
            return;
        }
        rescanMenu.rescanNow();
        Display.of(player).ifPresent(display -> display.showBriefly(DisplayParts.of(
                translations.text(player.profile(), "RESCAN_MUSIC_LIBRARY"), translations.text(player.profile(),
                        "RESCAN_RESCANNING")), 0));
        ScreenStack.of(player).push(progress(player));
    }

    /** Perl: INPUT.Time with settingsExitHandler — left or right saves the time, the message, back */
    private Screen time(Player player, LocalTime current) {
        TimeInput time = widgets.timeInput(player, TIME)
                .header(() -> translations.text(player.profile(), "RESCAN_TIMER_SET"))
                .value(current.toSecondOfDay());
        return time.onExit((value, exitType) -> {
            String type = exitType.toUpperCase(Locale.ROOT);
            if (type.equals("LEFT") || type.equals("RIGHT")) {
                rescanMenu.setTime(LocalTime.ofSecondOfDay(Math.floorMod(value, 86400)));
                Display.of(player).ifPresent(display -> display.showBriefly(
                        DisplayParts.ofPhysicalOnly(translations.text(player.profile(), "RESCAN_TIMER_SAVED")), 0));
                ScreenStack.of(player).goBack();
            }
        });
    }

    /** Perl: INPUT.Choice of the scan types with pref — the chosen one marked; play, add and right choose */
    private Screen types(Player player) {
        ChoiceList<RescanMenu.TypeOption> list = widgets.choiceList(player, CHOICE, rescanMenu.types())
                .header(() -> translations.text(player.profile(), "RESCAN_TIMER_TYPE"))
                .count()
                .label(option -> translations.text(player.profile(), option.type().nameToken()))
                .overlay(option -> Overlay.radio(option.chosen()))
                .initial(RescanMenu.TypeOption::chosen);
        list.onRight(option -> choose(list, option));
        list.onPlay((option, arg) -> choose(list, option));
        list.onAdd((option, arg) -> choose(list, option));
        return list;
    }

    private void choose(ChoiceList<RescanMenu.TypeOption> list, RescanMenu.TypeOption option) {
        rescanMenu.chooseType(option.type());
        list.items(rescanMenu.types());
        list.redraw();
    }

    // =================================================================================================================
    // The progress — Perl: setProgressMode, progressHeader, progressBar, progressOverlay, progressUpdate
    // =================================================================================================================

    /** One line of the progress list: a step, or the total after the scan */
    private record Row(Optional<ScanProgress.Step> step, long totalSeconds) {
    }

    /** Perl: the mode scanProgress — the steps of the scan, updated every second while it runs */
    private Screen progress(Player player) {
        ChoiceList<Row> list = widgets.choiceList(player, LIST, rows());
        list.header(() -> header(player, list.selected()))
                .headerOverlay(row -> " (" + (list.index() + 1) + " " + translations.text(player.profile(), "OF") + " "
                        + list.items().size() + ")")
                .label(row -> bar(player, row));
        list.index(Math.max(0, list.items().size() - 1));
        mailboxes.of(player.id()).schedule(() -> update(player, list), UPDATE);
        return list;
    }

    /** Perl: progressUpdate — the rows anew, on the last one if it was there; again in a second while scanning */
    private void update(Player player, ChoiceList<Row> list) {
        if (ScreenStack.of(player).top().orElse(null) != list) return;
        boolean atEnd = list.index() >= list.items().size() - 1;
        list.items(rows());
        if (atEnd) list.index(list.items().size() - 1);
        list.redraw();
        if (scanner.scanning()) mailboxes.of(player.id()).schedule(() -> update(player, list), UPDATE);
    }

    /** The steps, and after the scan a last row with the total time */
    private List<Row> rows() {
        ScanProgress progress = scanner.progress();
        List<Row> rows = new ArrayList<>();
        long total = 0;
        for (ScanProgress.Step step : progress.steps()) {
            rows.add(new Row(Optional.of(step), 0));
            if (!step.active()) total += step.finish() - step.start();
        }
        if (!progress.scanning()) rows.add(new Row(Optional.empty(), total));
        if (rows.isEmpty()) rows.add(new Row(Optional.empty(), 0));
        return rows;
    }

    /** Perl: progressHeader — the step (and its folder), running done/total, please wait, or complete */
    private String header(Player player, Row row) {
        if (row == null || row.step().isEmpty()) {
            return translations.text(player.profile(), "RESCANNING_SHORT") + (scanner.scanning() ? ""
                    : translations.text(player.profile(), "COMPLETE"));
        }
        ScanProgress.Step step = row.step().get();
        String line = translations.text(player.profile(), step.name().toUpperCase(Locale.ROOT) + "_PROGRESS")
                + step.folder().map(folder -> translations.text(player.profile(), "COLON") + " " + folder).orElse("");
        if (step.active()) {
            line += step.total() > 0 ? " " + translations.text(player.profile(), "RUNNING") + " " + step.done() + "/"
                    + step.total()
                    : " " + translations.text(player.profile(), "RESCAN_PLEASE_WAIT");
        } else {
            line += " " + translations.text(player.profile(), "COMPLETE");
        }
        return line;
    }

    /** Perl: progressBar — the bar while running, else the items and the time; the total time at the end */
    private String bar(Player player, Row row) {
        Display display = Display.of(player).orElse(null);
        if (row.step().isEmpty()) {
            if (scanner.scanning()) return display != null ? display.sliderBar(display.displayWidth(), 0, 0, false, false, null) : "";
            return translations.text(player.profile(), "TOTAL_TIME") + " " + duration(row.totalSeconds());
        }
        ScanProgress.Step step = row.step().get();
        if (step.active()) {
            double complete = step.total() > 0 ? (double) step.done() / step.total() : 0;
            return display != null ? display.sliderBar(display.displayWidth(), complete * 100, 0, false, false, null) : "";
        }
        return step.total() + " " + translations.text(player.profile(), "ITEMS") + " "
                + duration(step.finish() - step.start());
    }

    /** Perl: timeDigits and sprintf(":%02s") — h:mm:ss with the hours as two digits */
    private static String duration(long seconds) {
        return String.format("%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }
}
