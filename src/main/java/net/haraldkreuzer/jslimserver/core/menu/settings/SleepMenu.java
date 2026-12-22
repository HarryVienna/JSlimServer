package net.haraldkreuzer.jslimserver.core.menu.settings;

import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * The sleep menu of a controller (Perl: Slim::Control::Jive sleepSettingsQuery, sleepInXHash): while the sleep timer
 * runs when it ends and cancel; the end of the playing song, if it has an end; the sleep times. The displays step
 * through the same times with the sleep key ({@code core.screen.CommonFunctions}).
 */
public final class SleepMenu {

    /** Perl: the sleep times in minutes, of the menu and of the sleep key */
    public static final List<Integer> MINUTES = List.of(15, 30, 45, 60, 90);

    /** An entry of the sleep menu */
    public sealed interface Entry {
        /** "Sleeping in N minutes", no action (Perl: SLEEPING_IN_X_MINUTES) */
        record SleepingIn(int minutes) implements Entry {}

        /** sleep in these minutes; 0 cancels the timer (Perl: sleepInXHash — X_MINUTES, SLEEP_CANCEL) */
        record SleepFor(int minutes) implements Entry {}

        /** sleep at the end of the playing song (Perl: SLEEP_AT_END_OF_SONG, jiveendoftracksleep) */
        record EndOfSong() implements Entry {}
    }

    private SleepMenu() {
    }

    /** The entries for the player now; it runs in the player's mailbox (the playing song) */
    public static List<Entry> of(Player player) {
        List<Entry> entries = new ArrayList<>();
        if (player.sleepMinutes() > 0) {
            double now = System.currentTimeMillis() / 1000.0;
            entries.add(new Entry.SleepingIn((int) ((player.sleepTime() - now) / 60) + 1));
            entries.add(new Entry.SleepFor(0));
        }
        // bug 15675 - don't display 'end of song' option for radio streams
        boolean songWithEnd = player.playback()
                .filter(Playback::isPlaying)
                .map(playback -> playback.engine().playingSongDuration() > 0)
                .orElse(false);
        if (songWithEnd) entries.add(new Entry.EndOfSong());
        for (int minutes : MINUTES) entries.add(new Entry.SleepFor(minutes));
        return entries;
    }
}
