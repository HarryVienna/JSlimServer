package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;

/**
 * The Random Mix of a running player (Perl: the pluginData of RandomPlay and its caches rnd_idList_, rnd_years_ —
 * kept while the server runs, not stored). Kept by the player, changed only in its mailbox by {@link RandomMix};
 * the kind is volatile, so the status and the shuffle read it from anywhere.
 */
public final class RandomMixState implements AutoCloseable {

    private static final Player.Key<RandomMixState> KEY =
            Player.Key.perPlayer("random mix", player -> new RandomMixState());

    /** The Random Mix of the running player: which kind goes on, what is left to mix */
    public static RandomMixState of(Player player) {
        return player.get(KEY);
    }

    /** Perl: pluginData('type') — the mix that goes on, null if none */
    private volatile MixType type;
    /** Perl: pluginData('include_genres') — the genres a client named for this mix (by name), null: the setting's */
    Set<String> genres;
    /** The kind the ids are for */
    MixType idsFor;
    /** Perl: the cache rnd_idList_ — what is left of the shuffled ids (tracks, albums or artists) */
    final Deque<Long> ids = new ArrayDeque<>();
    /** Perl: the cache rnd_years_ — the years of the year mix that are left, in random order */
    final Deque<Integer> years = new ArrayDeque<>();
    /** Perl: the timer of _addTracksLater */
    ScheduledFuture<?> refillTimer;

    /** The mix that goes on (Perl: RandomPlay::Plugin::active) */
    public Optional<MixType> type() {
        return Optional.ofNullable(type);
    }

    void type(MixType type) {
        this.type = type;
    }

    /** Perl: $cache->remove('rnd_idList_' …) — a new mix starts with new shuffled ids */
    void forgetIds() {
        ids.clear();
        years.clear();
        idsFor = null;
    }

    void cancelRefill() {
        if (refillTimer != null) refillTimer.cancel(false);
        refillTimer = null;
    }

    @Override
    public void close() {
        cancelRefill();
        forgetIds();
        type = null;
        genres = null;
    }
}
