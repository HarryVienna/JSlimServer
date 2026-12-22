package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSettings;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmSounds;
import net.haraldkreuzer.jslimserver.core.alarm.AlarmTexts;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.Slider;
import net.haraldkreuzer.jslimserver.screen.widget.TimeInput;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;

/**
 * The alarm clock menus of a player's display, Settings > Alarm Clock (Perl: Slim::Buttons::Alarm): all alarms on or
 * off, one entry per alarm (on/off, time, days, alarm sound, shuffle, repeat, delete), add an alarm, the alarm volume.
 * <p>
 * The entries are typed ({@link Entry}) instead of Perl's item hashes; the lists are {@link ChoiceList}s, the time a
 * {@link TimeInput}, the volume a {@link Slider}. The alarm being edited is an {@link Edit}: a new alarm is saved only
 * once its time is set (Perl: saveAlarm), then every change saves it and rebuilds the top list.
 * <p>
 * TODO Perl: the knob position of a Transporter in the time input (prepKnob, updateKnob).
 */
@Component
public class AlarmMenu {

    private static final Logger LOGGER = LoggerFactory.getLogger(AlarmMenu.class);

    /** The names the button maps know the screens by */
    private static final String LIST = "INPUT.Choice";
    private static final String TIME = "INPUT.Time";
    private static final String BAR = "INPUT.Bar";
    /** Perl: "If the time hasn't yet been set, default it to 12 noon" */
    private static final long NOON = 43200;
    private static final long SECONDS_OF_A_DAY = 86400;
    /** Perl: @daysMenu — Monday first, Sunday last (ALARM_DAY1 … ALARM_DAY6, ALARM_DAY0) */
    private static final DayOfWeek[] DAYS = {DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY};

    private final Widgets widgets;
    private final PlayerSettingsService settings;
    private final AlarmSounds sounds;
    private final Translations translations;
    private final AlarmTexts alarmTexts;

    public AlarmMenu(Widgets widgets, PlayerSettingsService settings, AlarmSounds sounds,
                     Translations translations, AlarmTexts alarmTexts) {
        this.alarmTexts = alarmTexts;
        this.translations = translations;
        this.widgets = widgets;
        this.settings = settings;
        this.sounds = sounds;
    }

    /** Perl: setMode — the top list of the alarm clock, to push */
    public Screen screen(Player player) {
        return new Session(player).top;
    }

    // =================================================================================================================
    // The entries — Perl: the item hashes (title, type, checked, toggleFunc, items, rightFunc …)
    // =================================================================================================================

    /** An entry of the alarm menus; label is its text in the list (Perl: getName) */
    sealed interface Entry {
        String label();
    }

    /**
     * Perl: type 'menu' — a list of entries for an alarm: its own (alarm), the one of the list it is in, or a new one
     * (Add alarm)
     */
    record Submenu(String label, String header, Edit alarm, Function<Edit, List<Entry>> items) implements Entry {
    }

    /** Perl: type 'checkbox', 'radio', 'onOff' — right switches it */
    record Switch(String label, Kind kind, BooleanSupplier checked, Runnable toggle) implements Entry {
        enum Kind { CHECKBOX, RADIO, ON_OFF }
    }

    /** Perl: type 'time' — the time input for the alarm's time */
    record SetTime(String label) implements Entry {
    }

    /** Perl: type 'volume' — the slider of the alarm volume */
    record Volume(String label) implements Entry {
    }

    /** Perl: an entry without a type and its rightFunc — runs with the depth of its list */
    record Action(String label, IntConsumer run) implements Entry {
    }

    /** Perl: the alarm object of the mode param alarm_alarm — saved once it has a time */
    static final class Edit {
        AlarmSettings.Alarm alarm;
        boolean timeSet;

        Edit(AlarmSettings.Alarm alarm, boolean timeSet) {
            this.alarm = alarm;
            this.timeSet = timeSet;
        }
    }

    /** The alarm menus of one player while they are open; the top list is rebuilt after a change */
    private final class Session {

        private final Player player;
        private final ChoiceList<Entry> top;

        Session(Player player) {
            this.player = player;
            this.top = list(translations.text(player.profile(), "ALARM"), null, 0, topEntries());
        }

        // -------------------------------------------------------------------------------------------------------------
        // The lists
        // -------------------------------------------------------------------------------------------------------------

        /** Perl: %choiceBaseParams — header, name, overlayRef, headerAddCount and the exitHandler */
        private ChoiceList<Entry> list(String header, Edit edit, int depth, List<Entry> entries) {
            ChoiceList<Entry> list = widgets.choiceList(player, LIST, entries)
                    .header(() -> header)
                    .label(Entry::label)
                    .overlay(this::overlay)
                    .count();
            return list.onExit((entry, exitType) -> exit(list, entry, exitType, edit, depth));
        }

        /** Perl: getOverlay — the box, the radio button or on/off; else the arrow to the right */
        private Overlay overlay(Entry entry) {
            if (entry instanceof Switch s) {
                boolean checked = s.checked().getAsBoolean();
                return switch (s.kind()) {
                    case CHECKBOX -> Overlay.checkbox(checked);
                    case RADIO -> Overlay.radio(checked);
                    case ON_OFF -> Overlay.text(translations.text(player.profile(), checked ? "ALARM_ON"
                            : "ALARM_OFF"));
                };
            }
            return Overlay.text(Display.of(player).map(display -> display.symbols("rightarrow")).orElse(null));
        }

        /** Perl: exitHandler — right: exitRightHandler; left: back; else: pop */
        private void exit(ChoiceList<Entry> list, Entry entry, String exitType, Edit edit, int depth) {
            switch (exitType) {
                case "right" -> {
                    if (entry != null) right(list, entry, edit, depth);
                }
                case "left" -> ScreenStack.of(player).popRight();
                default -> ScreenStack.of(player).goBack();
            }
        }

        /** Perl: exitRightHandler */
        private void right(ChoiceList<Entry> list, Entry entry, Edit edit, int depth) {
            switch (entry) {
                case Submenu sub -> {
                    Edit alarm = sub.alarm() != null ? sub.alarm() : edit != null ? edit : newAlarm();
                    ScreenStack.of(player).push(list(sub.header(), alarm, depth + 1, sub.items().apply(alarm)));
                }
                case Switch s -> {
                    s.toggle().run();
                    list.redraw();
                }
                case SetTime t -> ScreenStack.of(player).push(timeInput(t, edit));
                case Volume v -> ScreenStack.of(player).push(volume(v));
                case Action a -> a.run().accept(depth);
            }
        }

        /** Perl: Slim::Utils::Alarm->new($client) — created when Add Alarm is entered */
        private Edit newAlarm() {
            LOGGER.debug("creating new alarm");
            return new Edit(AlarmSettings.Alarm.newDaily(AlarmSettings.Alarm.newId(), LocalTime.NOON, Instant.now()),
                    false);
        }

        /** Perl: type 'time' with timeExitHandler — left and right go back, then setAlarmTime */
        private Screen timeInput(SetTime entry, Edit edit) {
            TimeInput time = widgets.timeInput(player, TIME)
                    .header(entry::label)
                    .value(edit.timeSet ? AlarmTexts.time(edit.alarm) : NOON)
                    .cursor(0);
            return time.onExit((value, exitType) -> {
                String type = exitType.toUpperCase(Locale.ROOT);
                if (type.equals("LEFT") || type.equals("RIGHT")) {
                    ScreenStack.of(player).goBack();
                    setAlarmTime(edit, value);
                }
            });
        }

        /** Perl: type 'volume' — INPUT.Bar with the unscaled value in the header; each step adds its delta */
        private Screen volume(Volume entry) {
            return widgets.slider(player, BAR)
                    .range(() -> 0, () -> 100, () -> 0, 1)
                    .value(alarms().defaultVolume())
                    .header(value -> entry.label() + " (" + Math.round(value) + ")")
                    .onChange(change -> {
                        int delta = (int) (change.up() ? change.amount() : -change.amount());
                        update(s -> s.withDefaultVolume(Math.clamp(s.defaultVolume() + delta, 0, 100)));
                    });
        }

        // -------------------------------------------------------------------------------------------------------------
        // The menus — Perl: buildTopMenu, @alarmMenu, %menu, @daysMenu, @shuffleModeMenu, @deleteMenu,
        // buildPlaylistMenu
        // -------------------------------------------------------------------------------------------------------------

        /**
         * Perl: buildTopMenu — the alarms, Add alarm, the alarm volume (not with a fixed volume), and all alarms
         * on/off at the top (at the bottom without alarms)
         */
        private List<Entry> topEntries() {
            List<Entry> entries = new ArrayList<>();
            List<AlarmSettings.Alarm> alarms = alarms().daily();
            int count = 0;
            for (AlarmSettings.Alarm alarm : alarms) {
                count++;
                String name = translations.text(player.profile(), "ALARM_ALARM") + " " + count;
                entries.add(new Submenu(name + " (" + alarmTexts.displayStr(alarm) + ")", name, new Edit(alarm, true),
                        this::alarmEntries));
            }
            String add = translations.text(player.profile(), "ALARM_ADD");
            entries.add(new Submenu(add, add, null, this::addEntries));
            if (AlarmSettings.volumeOffered(settings.get(PlayerSettings.AREA, player.id())))
                entries.add(new Volume(translations.text(player.profile(), "ALARM_VOLUME")));
            Switch all = new Switch(translations.text(player.profile(), "ALARM_ALL_ALARMS"), Switch.Kind.ON_OFF,
                    () -> alarms().enabled(), () -> update(s -> s.withEnabled(!s.enabled())));
            if (alarms.isEmpty()) entries.add(all);
            else entries.addFirst(all);
            return entries;
        }

        /** Perl: @alarmMenu — the menu of one alarm */
        private List<Entry> alarmEntries(Edit edit) {
            return List.of(
                    new Switch(translations.text(player.profile(), "ALARM_ALARM"), Switch.Kind.ON_OFF,
                            () -> edit.alarm.enabled(),
                            () -> change(edit, alarm -> alarm.withEnabled(!alarm.enabled()))),
                    new SetTime(translations.text(player.profile(), "ALARM_SET_TIME")),
                    submenu("ALARM_SET_DAYS", edit, this::days),
                    submenu("ALARM_SELECT_PLAYLIST", edit, this::playlists),
                    submenu("SHUFFLE", edit, this::shuffleModes),
                    new Switch(translations.text(player.profile(), "ALARM_ALARM_REPEAT"), Switch.Kind.CHECKBOX,
                            () -> edit.alarm.repeat(), () -> change(edit, alarm -> alarm.withRepeat(!alarm.repeat()))),
                    submenu("ALARM_DELETE", edit, this::delete));
        }

        /**
         * Perl: [@alarmMenu[1 .. $#alarmMenu - 1, 0]] — for a new alarm the time comes first, on/off last, no delete
         */
        private List<Entry> addEntries(Edit edit) {
            List<Entry> all = alarmEntries(edit);
            List<Entry> entries = new ArrayList<>(all.subList(1, all.size() - 1));
            entries.add(all.getFirst());
            return entries;
        }

        private Submenu submenu(String token, Edit edit, Function<Edit, List<Entry>> items) {
            String label = translations.text(player.profile(), token);
            return new Submenu(label, label, edit, items);
        }

        /** Perl: @daysMenu with dayEnabled and toggleDay */
        private List<Entry> days(Edit edit) {
            List<Entry> entries = new ArrayList<>();
            entries.add(new Switch(translations.text(player.profile(), "ALARM_EVERY_DAY"), Switch.Kind.CHECKBOX,
                    () -> everyDay(edit.alarm), () -> change(edit, alarm -> withDays(alarm,
                            everyDay(alarm) ? EnumSet.noneOf(DayOfWeek.class) : EnumSet.allOf(DayOfWeek.class)))));
            for (DayOfWeek day : DAYS) {
                entries.add(new Switch(translations.text(player.profile(), "ALARM_DAY" + day.getValue() % 7),
                        Switch.Kind.CHECKBOX,
                        () -> edit.alarm.days().contains(day), () -> change(edit, alarm -> {
                            Set<DayOfWeek> days = alarm.days().isEmpty()
                                    ? EnumSet.noneOf(DayOfWeek.class) : EnumSet.copyOf(alarm.days());
                            if (!days.remove(day)) days.add(day);
                            return withDays(alarm, days);
                        })));
            }
            return entries;
        }

        /** Perl: everyDay — every day on (an alarm on one date counts as every day) */
        private static boolean everyDay(AlarmSettings.Alarm alarm) {
            return alarm.date().isPresent() || alarm.days().size() == 7;
        }

        /** An alarm on one date has no days (Perl: everyDay and day change nothing then) */
        private static AlarmSettings.Alarm withDays(AlarmSettings.Alarm alarm, Set<DayOfWeek> days) {
            return alarm.date().isPresent() ? alarm : alarm.withDays(days);
        }

        /**
         * Perl: buildPlaylistMenu — the sounds by kind as radio buttons; a kind with a single sound at the top, the
         * others as a list
         */
        private List<Entry> playlists(Edit edit) {
            List<Entry> entries = new ArrayList<>();
            for (AlarmSounds.Kind kind : sounds.all()) {
                List<Entry> choices = new ArrayList<>();
                for (AlarmSounds.Sound sound : kind.sounds()) {
                    choices.add(new Switch(sound.title(), Switch.Kind.RADIO,
                            () -> edit.alarm.playlist().equals(sound.url()),
                            () -> change(edit, alarm -> alarm.withSound(sound))));
                }
                if (choices.size() == 1 && kind.singleItem()) entries.add(choices.getFirst());
                else entries.add(new Submenu(kind.name(), kind.name(), edit, alarm -> choices));
            }
            return entries;
        }

        /** Perl: @shuffleModeMenu with shuffleModeSelected and toggleShuffleMode */
        private List<Entry> shuffleModes(Edit edit) {
            List<Entry> entries = new ArrayList<>();
            String[] tokens = {"SHUFFLE_OFF", "SHUFFLE_ON_SONGS", "SHUFFLE_ON_ALBUMS"};
            for (PlayerSettings.Shuffle mode : PlayerSettings.Shuffle.values()) {
                entries.add(new Switch(translations.text(player.profile(), tokens[mode.ordinal()]),
                        Switch.Kind.CHECKBOX,
                        () -> edit.alarm.shuffle().orElse(PlayerSettings.Shuffle.OFF) == mode,
                        () -> change(edit, alarm -> alarm.withShuffle(Optional.of(mode)))));
            }
            return entries;
        }

        /**
         * Perl: @deleteMenu — Cancel goes back; Delete removes the alarm, rebuilds the top list and, after the
         * message, goes back as many levels as the delete list is deep
         */
        private List<Entry> delete(Edit edit) {
            return List.of(
                    new Action(translations.text(player.profile(), "CANCEL"),
                            depth -> ScreenStack.of(player).popRight()),
                    new Action(translations.text(player.profile(), "ALARM_DELETE"), depth -> {
                        update(s -> s.delete(edit.alarm.id()));
                        rebuildTop(null);
                        // Perl: the callback of the showBriefly — back when the message ends
                        Display.of(player).ifPresent(display -> display.showBriefly(
                                Lines.builder().line0(translations.text(player.profile(), "ALARM_DELETING")).build(),
                                Brief.of(Duration.ZERO).withPopup(Popup.NONE).withDone(() -> {
                                    for (int i = 1; i <= depth; i++) ScreenStack.of(player).popRight();
                                })));
                    }));
        }

        // -------------------------------------------------------------------------------------------------------------
        // Saving — Perl: setAlarmTime, saveAlarm
        // -------------------------------------------------------------------------------------------------------------

        /**
         * Perl: setAlarmTime — the message, the time (an epoch value makes an alarm on one date), and the alarm is
         * enabled and saved: the user has set a time explicitly
         */
        private void setAlarmTime(Edit edit, long time) {
            Display.of(player).ifPresent(display -> display.showBriefly(
                    DisplayParts.ofPhysicalOnly(translations.text(player.profile(), "ALARM_SAVING")), 0));
            if (time >= SECONDS_OF_A_DAY) {
                LocalDateTime at = LocalDateTime.ofInstant(Instant.ofEpochSecond(time), ZoneId.systemDefault());
                edit.alarm = edit.alarm.withTime(at.toLocalTime()).withDate(Optional.of(at.toLocalDate()))
                        .withDays(Set.of());
            } else {
                edit.alarm = edit.alarm.withTime(LocalTime.ofSecondOfDay(time));
            }
            edit.timeSet = true;
            edit.alarm = edit.alarm.withEnabled(true);
            save(edit);
        }

        /** A change of the alarm, then saveAlarm */
        private void change(Edit edit, UnaryOperator<AlarmSettings.Alarm> change) {
            edit.alarm = change.apply(edit.alarm);
            save(edit);
        }

        /** Perl: saveAlarm — only with a time; then the top list is rebuilt with the alarm selected */
        private void save(Edit edit) {
            if (!edit.timeSet) {
                LOGGER.debug("Alarm has no time set.  Not saving");
                return;
            }
            AlarmSettings.Alarm saved = edit.alarm;
            update(s -> s.save(saved));
            rebuildTop(saved.id());
        }

        /** Perl: buildTopMenu($client, $selectedId) */
        private void rebuildTop(String selectedId) {
            List<Entry> entries = topEntries();
            top.items(entries);
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i) instanceof Submenu sub && sub.alarm() != null
                        && sub.alarm().alarm.id().equals(selectedId)) {
                    top.index(i);
                }
            }
        }

        private AlarmSettings alarms() {
            return settings.get(AlarmSettings.AREA, player.id());
        }

        /** The alarm clock (core.alarm AlarmClock) plans anew on the changed settings */
        private void update(UnaryOperator<AlarmSettings> change) {
            settings.update(AlarmSettings.AREA, player.id(), change);
        }
    }
}
