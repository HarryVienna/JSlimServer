package net.haraldkreuzer.jslimserver.core.randommix;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.CommandListener;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Source;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.player.ShuffleInhibitor;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.SequencedMap;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Random Mix (Perl: Slim::Plugin::RandomPlay — Mixer playRandom, findAndAdd; Plugin commandCallback, cliRequest,
 * active; a part of the core here): starts a mix of tracks, albums, artists or a year with
 * the genre filter, keeps it going while the queue plays, and ends it when the user loads or clears the queue.
 * Everything runs in the player's mailbox; what it does to the queue goes through {@link PlayerControl} as
 * {@link PlayerCommand.Internal} with the source {@link Source#RANDOM_MIX}.
 * <p>
 * Unlike Perl: the brief message of an album, artist or year mix is the name of the kind without Perl's trailing ": ".
 * TODO Perl: no message while a visualiser screensaver runs (Slim::Buttons::Common::mode =~ /^SCREENSAVER./).
 */
@Component
public class RandomMix implements CommandListener, ShuffleInhibitor {

    private static final Logger LOGGER = LoggerFactory.getLogger(RandomMix.class);

    /** Perl: setTimer($client, time() + 10, \&_addTracksLater) */
    static final Duration ADD_LATER = Duration.ofSeconds(10);
    /** Perl: showBriefly(…, 2) */
    private static final int BRIEF_MS = 2000;

    private final Players players;
    private final PlayerMailboxes mailboxes;
    private final PlayerControl control;
    private final SettingsStore settings;
    private final RandomMixLibrary library;
    private final Translations translations;

    public RandomMix(Players players, PlayerMailboxes mailboxes, PlayerControl control, SettingsStore settings,
                     RandomMixLibrary library, Translations translations) {
        this.players = players;
        this.mailboxes = mailboxes;
        this.control = control;
        this.settings = settings;
        this.library = library;
        this.translations = translations;
    }

    // =================================================================================================================
    // Starting, ending, asking
    // =================================================================================================================

    /**
     * Perl: cliRequest and playRandom($client, $type) — a new mix of the kind replaces the queue and plays
     *
     * @param genres the genres of this mix by name (Perl: the tags genres, genre_id), null: the setting's
     * @param fadeIn seconds the volume fades in (an alarm), null if not
     */
    public void start(PlayerId id, MixType type, Set<String> genres, Double fadeIn) {
        inMailbox(id, player -> {
            RandomMixState.of(player).genres = genres != null ? Set.copyOf(genres) : null;
            play(player, type, false, fadeIn);
        });
    }

    /**
     * Perl: handlePlayOrAdd with add — clearClientGenres, then playRandom($client, $type, 1): the mix's tracks are
     * added to the queue that plays, and the mix goes on
     */
    public void add(PlayerId id, MixType type) {
        inMailbox(id, player -> {
            RandomMixState.of(player).genres = null;
            play(player, type, true, null);
        });
    }

    /**
     * Perl: ProtocolHandler::overridePlayback — the playback reached a randomplay:// URL. The mix starts after the
     * playback has left the URL (posted into the mailbox), so that its new queue does not change the queue under the
     * playback's feet.
     *
     * @param dontContinue a one-off mix (Perl: randomplay disable right after)
     */
    public void startFromUrl(PlayerId id, MixType type, Set<String> genres, boolean dontContinue, Double fadeIn) {
        mailboxes.of(id).post(() -> {
            start(id, type, genres, fadeIn);
            if (dontContinue) stop(id);
        });
    }

    /** Perl: randomplay disable — the mix ends without a message (pluginData disableMix) */
    public void stop(PlayerId id) {
        inMailbox(id, player -> {
            if (RandomMixState.of(player).type().isPresent()) end(player, false);
        });
    }

    /**
     * Perl: chooseGenre → toggleGenreState — a genre in or out of every mix (the setting excludedGenres); the mixes
     * take the new genres with their next tracks (onSettings)
     */
    public void chooseGenre(String name, boolean included) {
        settings.update(ServerSettings.AREA, s -> {
            Set<String> excluded = new HashSet<>(s.randomMix().excludedGenres());
            if (included) excluded.remove(name);
            else excluded.add(name);
            return s.withRandomMix(s.randomMix().withExcludedGenres(excluded));
        });
    }

    /** Perl: genreSelectAllOrNone — all genres in (none excluded) or all out */
    public void chooseAllGenres(boolean included) {
        Set<String> excluded = included ? Set.of() : Set.copyOf(library.genreNames());
        settings.update(ServerSettings.AREA, s -> s.withRandomMix(s.randomMix().withExcludedGenres(excluded)));
    }

    /** The genres of the library with whether the mixes take them (Perl: getGenres with enabled) */
    public SequencedMap<String, Boolean> genres() {
        Set<String> excluded = prefs().excludedGenres();
        SequencedMap<String, Boolean> genres = new LinkedHashMap<>();
        for (String name : library.genreNames()) genres.put(name, !excluded.contains(name));
        return genres;
    }

    /** Perl: RandomPlay::Plugin::active — the kind of the mix that goes on */
    public Optional<MixType> active(PlayerId id) {
        return players.of(id).flatMap(player -> RandomMixState.of(player).type());
    }

    /** Perl: Playlist::shuffle — "If Random Play mode is active, return 0" */
    @Override
    public boolean inhibitsShuffle(PlayerId player) {
        return active(player).isPresent();
    }

    // =================================================================================================================
    // Keeping it going — Perl: commandCallback
    // =================================================================================================================

    /**
     * Perl: $stopcommands — a clear, or a load that does not load a randomplay:// URL, replaces the mix's queue: the
     * mix ends before the command runs, whoever gives it (the user or the alarm clock), so that the new queue plays
     * with the player's shuffle mode, which the mix had switched off. The user sees a message.
     * <p>
     * Unlike Perl: the mix ends before the load, not after it (Perl's load of a user still plays unshuffled), and the
     * alarm clock's load ends it like any other (Perl: the alarm clock sends 'randomplay disable' itself and the
     * callback ignores its requests).
     */
    @Override
    public void starting(Player player, PlayerCommand command, Optional<Source> source) {
        if (source.equals(Optional.of(Source.RANDOM_MIX)) || RandomMixState.of(player).type().isEmpty()) return;
        boolean replaces = switch (command) {
            case PlayerCommand.Clear clear -> true;
            case PlayerCommand.Load load -> !startsAMix(load.items());
            default -> false;
        };
        if (replaces) end(player, source.isEmpty());
    }

    /** Perl: commandCallback — a deletion after the streaming song fills up. "Don't respond to callback for ourself." */
    @Override
    public void executed(Player player, PlayerCommand command, Optional<Source> source) {
        if (source.isPresent() || RandomMixState.of(player).type().isEmpty() || !prefs().continuous()) return;
        Playback playback = player.playback().orElse(null);
        if (playback == null) return;
        if (command instanceof PlayerCommand.Delete delete && delete.index() > playback.streamingSongIndex()) {
            moved(player);
        }
    }

    /** Perl: commandCallback on playlist newsong — "New song detected" */
    @EventListener
    public void onNewSong(PlayerEvent.NewSong song) {
        inMailbox(song.playerId(), player -> {
            if (RandomMixState.of(player).type().isPresent() && prefs().continuous()) moved(player);
        });
    }

    /** Perl: setChange exclude_genres → _resetCache — every player's mix takes the new genres from now on */
    @EventListener
    public void onSettings(SettingsChanged.Global<ServerSettings> change) {
        if (change.before().randomMix().excludedGenres().equals(change.after().randomMix().excludedGenres())) return;
        for (Player player : players.all()) mailboxes.of(player.id()).post(() -> RandomMixState.of(player).forgetIds());
    }

    /**
     * Perl: commandCallback — the played songs beyond oldtracks go, then the mix fills up: at once when the end of
     * the queue is near (Bug 16890), else in 10 seconds
     */
    private void moved(Player player) {
        Playback playback = player.playback().orElseThrow();
        RandomMixState state = RandomMixState.of(player);
        ServerSettings.RandomMix prefs = prefs();
        int songIndex = playback.streamingSongIndex();
        int count = playback.count();

        if (songIndex > 0 && songIndex > prefs.oldTracks()) {
            LOGGER.info("{}: Stripping off {} completed track(s)", player.id(), songIndex - prefs.oldTracks());
            for (int i = 0; i < songIndex - prefs.oldTracks(); i++) execute(player, new PlayerCommand.Delete(0));
        }

        state.cancelRefill();
        if (count - songIndex > prefs.newTracks() / 2.0) {
            state.refillTimer = mailboxes.of(player.id()).schedule(() -> addLater(player), ADD_LATER);
        } else {
            state.type().ifPresent(type -> play(player, type, true, null));
        }
    }

    /** Perl: _addTracksLater */
    private void addLater(Player player) {
        RandomMixState.of(player).refillTimer = null;
        RandomMixState.of(player).type().ifPresent(type -> play(player, type, true, null));
    }

    // =================================================================================================================
    // The mixer — Perl: Mixer::playRandom, findAndAdd
    // =================================================================================================================

    /** Perl: playRandom($client, $type, $addOnly) — a new queue, or tracks added to the one that plays */
    private void play(Player player, MixType type, boolean addOnly, Double fadeIn) {
        Playback playback = player.playback().orElse(null);
        if (playback == null) return;
        RandomMixState state = RandomMixState.of(player);
        ServerSettings.RandomMix prefs = prefs();
        MixType current = state.type().orElse(null);
        if (type != current) state.forgetIds();

        int songIndex = playback.streamingSongIndex();
        int remaining = playback.count() - songIndex - 1;
        LOGGER.debug("{}: {} songs remaining, songIndex = {}", player.id(), remaining, songIndex);

        // Work out how many items need adding
        int numItems;
        if (type.byTracks()) {
            numItems = addOnly ? Math.max(0, prefs.newTracks() - remaining) : prefs.newTracks();
        } else {
            // Old artist/album is finished or new random mix started. Add a new one
            numItems = type != current || !addOnly || remaining <= 0 ? 1 : 0;
        }

        if (numItems > 0) {
            for (int i = 0; i < 2; i++) {
                if (i == 0 || type.byTracks() && playback.count() == 1 && prefs.continuous()) {
                    // 2nd time round just add tracks to end
                    findAndAdd(player, type, numItems, i == 0 ? addOnly : true, i == 0 ? fadeIn : null);
                }
            }
            // Do a show briefly the first time things are added, or every time a new album/artist/year is added
            if (!addOnly || type != current || !type.byTracks()) {
                brief(player, addOnly ? "ADDING_TO_PLAYLIST" : "NOW_PLAYING",
                        type == MixType.TRACK ? type.token() : type.itemToken());
            }
            // Never show random as modified, since its a living playlist
            playback.modified(false);
        }

        // BUG 5444: store the status so that users re-visiting the random mix will see a continuous mode state
        if (prefs.continuous()) state.type(type);
        LOGGER.info("{}: Playing {} {} mode with {} items", player.id(), prefs.continuous() ? "continuous" : "static",
                type, playback.count());
    }

    /**
     * Perl: findAndAdd — the next ids of the shuffled list (a new list when it is used up); the first replaces the
     * queue and plays unless only adding, the others are added
     */
    private void findAndAdd(Player player, MixType type, int limit, boolean addOnly, Double fadeIn) {
        RandomMixState state = RandomMixState.of(player);
        if (state.ids.isEmpty() || state.idsFor != type) newIds(state, type);

        List<Long> chosen = new ArrayList<>();
        while (chosen.size() < limit && !state.ids.isEmpty()) chosen.add(state.ids.poll());
        if (chosen.isEmpty()) {
            LOGGER.warn("{}: Didn't get a valid object for findAndAdd()!", player.id());
            return;
        }
        LOGGER.info("{}: {} {} {}", player.id(), addOnly ? "Adding" : "Playing", type, chosen);

        List<QueueItem> first = library.items(type, chosen.subList(0, 1));
        List<QueueItem> rest = library.items(type, chosen.subList(1, chosen.size()));
        execute(player, addOnly ? new PlayerCommand.Add(first, Origin.LIBRARY)
                : new PlayerCommand.Load(first, null, null, false, Origin.LIBRARY, fadeIn));
        if (!rest.isEmpty()) execute(player, new PlayerCommand.Add(rest, Origin.LIBRARY));
    }

    /** Perl: getIdList — the shuffled ids of the kind; a year mix takes the next random year (Perl: getRandomYear) */
    private void newIds(RandomMixState state, MixType type) {
        List<Long> genreIds = library.genreIds(state.genres, prefs().excludedGenres());
        Integer year = null;
        if (type == MixType.YEAR) {
            if (state.years.isEmpty()) state.years.addAll(library.shuffledYears(genreIds, ThreadLocalRandom.current()));
            year = state.years.poll();
            LOGGER.debug("Selected year {}", year);
        }
        boolean balanced = settings.get(ServerSettings.AREA).queue().balancedShuffle();
        state.ids.clear();
        if (type != MixType.YEAR || year != null) {
            state.ids.addAll(library.shuffledIds(type, genreIds, year, balanced, ThreadLocalRandom.current()));
        }
        state.idsFor = type;
    }

    /** Perl: playRandom 'disable' — "Cyclic mode ended"; the message unless the mix was ended by a command */
    private void end(Player player, boolean message) {
        LOGGER.info("{}: Cyclic mode ended", player.id());
        RandomMixState state = RandomMixState.of(player);
        state.cancelRefill();
        state.type(null);
        state.genres = null;
        if (message) {
            DisplayParts parts = new DisplayParts();
            parts.line = Arrays.asList(translations.text("RANDOMMIX"), translations.text("RANDOMMIX_DISABLED"));
            parts.popup = new Popup.Text(List.of(translations.text("RANDOMMIX_DISABLED")));
            Display.showBriefly(player, parts, 0);
        }
    }

    // =================================================================================================================

    private void execute(Player player, PlayerCommand command) {
        control.execute(player.id(), new PlayerCommand.Internal(Source.RANDOM_MIX, command));
    }

    /** Perl: showBriefly({jive => undef, line => [$line1, $string]}, 2) — only on the player's display */
    private void brief(Player player, String line1Token, String line2Token) {
        DisplayParts parts = new DisplayParts();
        parts.line = Arrays.asList(translations.text(line1Token), translations.text(line2Token));
        parts.popup = Popup.NONE;
        Display.showBriefly(player, parts, BRIEF_MS);
    }

    /** Perl: $request->getParam('_item') =~ /^randomplay:/ — loading a randomplay:// URL starts a mix itself */
    private static boolean startsAMix(List<QueueItem> items) {
        return items.stream().anyMatch(item -> item.url() != null && item.url().startsWith(RandomMixProtocol.SCHEME + ":"));
    }

    private ServerSettings.RandomMix prefs() {
        return settings.get(ServerSettings.AREA).randomMix();
    }

    private void inMailbox(PlayerId id, Consumer<Player> action) {
        mailboxes.of(id).run(() -> players.of(id).ifPresent(action));
    }
}
