package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.MixerControl;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent.StatusShown.IconStyle;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylistPosition;
import net.haraldkreuzer.jslimserver.core.library.SavedPlaylists;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import net.haraldkreuzer.jslimserver.core.playback.PlaybackEngine;
import net.haraldkreuzer.jslimserver.core.playback.SeekData;
import net.haraldkreuzer.jslimserver.core.playback.Song;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand.Origin;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.function.UnaryOperator;

/**
 * Executes the {@link PlayerCommand}s in the player's mailbox (Perl: Slim::Control::Commands playcontrolCommand,
 * timeCommand, mixerCommand, powerCommand, sleepCommand, playlistJumpCommand, playlistDelete/Move/Clear/Shuffle/
 * RepeatCommand, playlistZapCommand, playlistXtracksCommand, playlistXitemCommand, the loaded playlist of playlistSaveCommand and
 * playlistsRenameCommand — the logic; the LMS parameters are parsed by control).
 * <p>
 * Power, volume and mute are stored in PlayerSettings, the sequence numbers and the sleep timer are kept by the
 * {@link Player}; the device follows the settings (core.slimproto DeviceSettings). The transport and the queue are the
 * player's {@link Playback}.
 */
@Component
public class PlayerControl {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerControl.class);

    private final PlayerMailboxes mailboxes;
    private final SavedPlaylistPosition savedPlaylistPosition;
    private final Players players;
    private final PlayerSettingsService settings;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<CommandListener> listeners;
    private final VolumeFades fades;
    private final SavedPlaylists savedPlaylists;

    public PlayerControl(PlayerMailboxes mailboxes, SavedPlaylistPosition savedPlaylistPosition, Players players,
                         PlayerSettingsService settings, ApplicationEventPublisher events,
                         ObjectProvider<CommandListener> listeners, VolumeFades fades, SavedPlaylists savedPlaylists) {
        this.savedPlaylists = savedPlaylists;
        this.fades = fades;
        this.listeners = listeners;
        this.mailboxes = mailboxes;
        this.savedPlaylistPosition = savedPlaylistPosition;
        this.players = players;
        this.settings = settings;
        this.events = events;
    }

    /**
     * Runs the command in the player's mailbox (at once if called from there); false if the player is unknown or has
     * not sent its HELO yet. The {@link CommandListener}s hear of it when it was done.
     */
    public boolean execute(PlayerId id, PlayerCommand command) {
        return execute(id, command, false);
    }

    /**
     * Runs the command on behalf of an external protocol request that already announces the command itself;
     * {@link CommandListener}s still observe the execution with {@code announcedExternally = true}.
     */
    public boolean executeAnnounced(PlayerId id, PlayerCommand command) {
        return execute(id, command, true);
    }

    /**
     * Publishes a stream title update in the player's mailbox when the player is currently playing {@code url}.
     * Used by external protocols whose continuous audio stream switches tracks or refreshes live metadata.
     */
    public boolean notifyStreamTitle(PlayerId id, String url, String title) {
        return mailboxes.of(id).call(() -> players.of(id)
                .flatMap(Player::playback)
                .map(playback -> playback.notifyStreamTitle(url, title))
                .orElse(false));
    }

    private boolean execute(PlayerId id, PlayerCommand command, boolean announcedExternally) {
        return mailboxes.of(id).call(() -> {
            Player player = players.of(id).orElse(null);
            if (player == null || player.playback().isEmpty()) return false;
            run(player, command, announcedExternally);
            return true;
        });
    }

    /**
     * Executes the command and tells the listeners that it starts, then whether it was done (Perl: executeRequest — a
     * request has its place among the notifications from its start and is notified only when it is done)
     */
    private void run(Player player, PlayerCommand command) {
        run(player, command, false);
    }

    private void run(Player player, PlayerCommand command, boolean announcedExternally) {
        PlayerCommand executed = plain(command);
        Optional<PlayerCommand.Source> source = source(command);
        listeners.orderedStream().forEach(listener -> listener.starting(player, executed, source, announcedExternally));
        boolean done = apply(player, command);
        listeners.orderedStream().forEach(listener -> {
            if (done) listener.executed(player, executed, source);
            else listener.skipped(player, executed, source);
        });
    }

    /** The command without the wrappers of a controller and a source */
    private static PlayerCommand plain(PlayerCommand command) {
        return switch (command) {
            case PlayerCommand.Internal i -> plain(i.command());
            case PlayerCommand.FromController c -> plain(c.command());
            default -> command;
        };
    }

    /** Who in the server gave the command; empty: the user */
    private static Optional<PlayerCommand.Source> source(PlayerCommand command) {
        return switch (command) {
            case PlayerCommand.Internal i -> Optional.of(i.source());
            case PlayerCommand.FromController c -> source(c.command());
            default -> Optional.empty();
        };
    }

    /**
     * Executes the command; false if it had nothing to do (Perl: the command returns before $request->setStatusDone —
     * power to the state the player is in, playlist jump in an empty playlist). Invalid parameters are refused before,
     * by control.
     */
    private boolean apply(Player player, PlayerCommand command) {
        Playback playback = player.playback().orElseThrow();
        return switch (command) {
            case PlayerCommand.SetPower p -> setPower(player, playback, p.on(), p.noPlay());
            case PlayerCommand.Jump j -> jump(player, playback, j.index(), j.relative(), j.noPlay(), j.fadeIn());
            case PlayerCommand.FromController c -> fromController(player, c);
            case PlayerCommand.Internal i -> apply(player, i.command());
            case PlayerCommand.Play p -> done(() -> play(player, playback, p.fadeIn()));
            case PlayerCommand.Pause p -> done(() -> pause(player, playback, p.pause(), p.fadeIn()));
            case PlayerCommand.Stop s -> done(() -> stop(player, playback));
            case PlayerCommand.Seek s -> done(() -> seek(player, playback, s.seconds(), s.relative()));
            case PlayerCommand.SetVolume v -> done(() -> setVolume(player, v.value(), v.relative()));
            case PlayerCommand.SetMixer m -> done(() -> setMixer(player, m.control(), m.value(), m.relative()));
            case PlayerCommand.SetMuting m -> done(() -> setMuting(player, m.mute()));
            case PlayerCommand.Sleep s -> done(() -> sleep(player, s.after()));
            case PlayerCommand.SleepEndOfTrack s -> playback.isPlaying()
                    && done(() -> sleep(player, Duration.ofMillis(Math.round(playback.playingSongLeft() * 1000))));
            case PlayerCommand.SetName n -> done(() -> setName(player, n.name()));
            case PlayerCommand.Delete d -> done(() -> delete(playback, d.index()));
            case PlayerCommand.Zap z -> done(() -> zap(player, playback, z));
            case PlayerCommand.Move m -> done(() -> move(playback, m.from(), m.to()));
            case PlayerCommand.Clear c -> done(() -> clear(playback));
            case PlayerCommand.SetShuffle s -> done(() -> setShuffle(playback, s.mode()));
            case PlayerCommand.SetRepeat r -> done(() -> setRepeat(playback, r.mode()));
            case PlayerCommand.Load l -> done(() -> load(player, playback, l));
            case PlayerCommand.Add a -> done(() -> add(player, playback, a.items(), a.origin()));
            case PlayerCommand.Insert i -> done(() -> insert(playback, i.items(), i.origin()));
            case PlayerCommand.Remove r -> done(() -> remove(playback, r.items()));
            case PlayerCommand.RestoreQueue r -> done(() -> restoreQueue(player, playback, r.snapshot()));
            case PlayerCommand.MarkSaved m -> markSaved(player, playback, m.playlist(), m.ifSameTracks());
        };
    }

    /** A command that is always done (Perl: setStatusDone at its end, whatever it changed) */
    private static boolean done(Runnable command) {
        command.run();
        return true;
    }

    private PlayerSettings settings(Player player) {
        return settings.get(PlayerSettings.AREA, player.id());
    }

    private void update(Player player, UnaryOperator<PlayerSettings> change) {
        settings.update(PlayerSettings.AREA, player.id(), change);
    }

    private boolean poweredOn(Player player) {
        return settings(player).power().on();
    }

    /**
     * Perl: mixerCommand, powerCommand — the seq_no of a SqueezePlay is kept by the player, the controller's sequence
     * goes with the gain frame of this command only and is cleared after it
     */
    private boolean fromController(Player player, PlayerCommand.FromController command) {
        if (command.seqNo() != null) player.sequenceNumber(command.seqNo());
        player.controllerSequence(command.controllerSequenceId(), command.controllerSequenceNumber());
        try {
            return apply(player, command.command());
        } finally {
            player.controllerSequence(null, null);
        }
    }

    /**
     * Perl: playcontrolCommand play — resume if paused (the status briefly); a player that does not play yet plays the
     * current entry through playlist jump ("Bug 6813, 'play' from CLI needs to work the same as IR play button"), with
     * its status; the volume fades in over fadeIn seconds (null: the player's own fade)
     */
    private void play(Player player, Playback playback, Double fadeIn) {
        if (playback.isPaused()) {
            powerOnToPlay(player);
            playback.resume(fadeIn);
            statusShown(player, false, null, true);
        } else if (!inPlayMode(playback)) {
            jump(player, playback, playback.playingSongIndex(), false, false, fadeIn);
        }
    }

    /** Perl: the showBriefly(currentSongLines) of playcontrolCommand and playlistJumpCommand */
    private void statusShown(Player player, boolean jump, IconStyle style, boolean popup) {
        events.publishEvent(new PlayerEvent.StatusShown(player.id(),jump, style, popup));
    }

    /** Perl: playcontrolCommand stop — the status unless it was stopped already */
    private void stop(Player player, Playback playback) {
        boolean stopped = playback.isStopped();
        playback.stop();
        if (!stopped) statusShown(player, false, null, true);
    }

    /** Delegates seeking to an external protocol handler if it handles it, else seeks locally in the playback engine */
    private void seek(Player player, Playback playback, double seconds, boolean relative) {
        Song playing = playback.playingSong();
        if (playing != null && playing.getHandler() != null
                && playing.getHandler().handleSeek(player.id(), playing.getItem().url(), seconds, relative)) {
            return;
        }
        playback.jumpToTime(seconds, relative);
    }

    /**
     * Perl: Slim::Player::Source::playmode play / resume — "if (!$client->power()) {$client->power(1);}": a player
     * that is off is switched on to play; without resuming by itself (the play follows)
     */
    private void powerOnToPlay(Player player) {
        if (!poweredOn(player)) apply(player, new PlayerCommand.SetPower(true, true));
    }

    /**
     * Perl: playcontrolCommand pause — pause only from play, resume if paused and play is wanted, start a player that
     * does not play yet through playlist jump, both with the fade in; the status briefly when it changed. TODO Perl:
     * _suppressShowBriefly of the command (its only caller in Perl is Player::power, here {@link #setPower} itself).
     */
    private void pause(Player player, Playback playback, Boolean pause, Double fadeIn) {
        boolean wantPause = pause != null ? pause : inPlayMode(playback);
        if (wantPause) {
            if (inPlayMode(playback)) {
                playback.pause();
                statusShown(player, false, null, true);
            }
        } else if (playback.isPaused()) {
            powerOnToPlay(player);
            playback.resume(fadeIn);
            statusShown(player, false, null, true);
        } else if (!inPlayMode(playback)) {
            jump(player, playback, playback.playingSongIndex(), false, false, fadeIn);
        }
    }

    /**
     * Perl: Source::playmode eq 'play' — neither stopped nor paused, also while the song buffers; an input of the
     * player (line in) stays there, as nothing streams. Play and pause compare this mode, not the playing state.
     */
    private static boolean inPlayMode(Playback playback) {
        return playback.isPlaying(false);
    }

    /**
     * Perl: mixerCommand volume — a muted player is unmuted first and a relative change starts from 0 ("to mimick
     * the IR behaviour"); a running fade stops (VolumeFades, at the change of the settings).
     */
    private void setVolume(Player player, int value, boolean relative) {
        PlayerSettings now = settings(player);
        int old = now.audio().volume();
        if (now.playback().muted()) {
            update(player, s -> s.withPlayback(s.playback().withMuted(false)));
            old = 0;
            events.publishEvent(new PlayerEvent.MutingChanged(player.id(),false));
        }
        volume(player, relative ? old + value : value);
    }

    /**
     * Perl: Commands nameCommand — the name in the settings; the device and the controllers follow its change
     * (SettingsChanged.PerPlayer, the same as any other way to change it)
     */
    private void setName(Player player, String name) {
        LOGGER.debug("PLAYERNAMECHANGE: {}", name);
        update(player, s -> s.withName(name));
    }

    /**
     * Perl: Client::volume — at most 100; below 0 only while muted (the muted volume is the negative one). Stored in
     * the settings; the device follows them (core.slimproto DeviceSettings).
     */
    private void volume(Player player, int volume) {
        int newVolume = Math.min(100, volume) < 0 && !settings(player).playback().muted() ? 0 : Math.min(100, volume);
        update(player, s -> s.withAudio(s.audio().withVolume(newVolume)));
        LOGGER.info("Volume set to {} for player {}", newVolume, player.id());
        events.publishEvent(new PlayerEvent.VolumeChanged(player.id(),newVolume));
    }

    /**
     * Perl: mixerCommand bass/treble/pitch/stereoxl and Client::_mixerPrefs — the device gets the change through the
     * settings (slimproto DeviceSettings).
     */
    private void setMixer(Player player, MixerControl control, int value, boolean relative) {
        DeviceProfile.Range range = player.profile().mixer().range(control);
        update(player, s -> {
            int now = s.audio().mixer(control);
            return s.withAudio(s.audio().withMixer(control, range.clamp(relative ? now + value : value)));
        });
    }

    /**
     * Perl: mixerCommand muting and Player::mute — the muted player keeps its volume as a negative number (gain 0),
     * unmuting turns it positive again. With a short fade (fade_volume ∓0.3125, \&_mixer_mute): muting fades down,
     * then mutes; unmuting clears the mute at once, fades up, then the volume is positive again.
     */
    private void setMuting(Player player, Boolean mute) {
        PlayerSettings now = settings(player);
        boolean muted = now.playback().muted();
        boolean wantMuted = mute != null ? mute : !muted;
        if (wantMuted == muted) return;

        LOGGER.info("{}ing, volume is [{}]", wantMuted ? "Mut" : "Unmut", now.audio().volume());
        if (wantMuted) {
            fades.fade(player, -PlaybackEngine.SHORT_FADE, () -> mute(player));
        } else {
            update(player, s -> s.withPlayback(s.playback().withMuted(false)));
            events.publishEvent(new PlayerEvent.MutingChanged(player.id(),false));
            fades.fade(player, PlaybackEngine.SHORT_FADE, () -> {
                // Perl: Player::mute — the volume positive again (unless the user set one meanwhile)
                int volume = settings(player).audio().volume();
                if (volume < 0) volume(player, -volume);
            });
        }
    }

    /** Perl: _mixer_mute → Player::mute at the end of the fade down — muted, the volume negative */
    private void mute(Player player) {
        if (settings(player).playback().muted()) return;
        int volume = settings(player).audio().volume();
        update(player, s -> s.withPlayback(s.playback().withMuted(true)));
        volume(player, -volume);
        events.publishEvent(new PlayerEvent.MutingChanged(player.id(),true));
    }

    /**
     * Perl: powerCommand and Player::power — null toggles. Off: remember whether it played, pause mid track (or leave
     * it paused) if powerOnResume pauses at power off, else stop; off. On: on (a dark
     * display gets level 1), resume after powerOnResume unless noPlay. The device follows the settings (aude,
     * brightness: core.slimproto DeviceSettings), the screens follow PowerChanged (core.screen PowerScreens). False if
     * the player is in that state already (Perl: $newpower == $client->power, not done).
     */
    private boolean setPower(Player player, Playback playback, Boolean on, boolean noPlay) {
        boolean wasOn = poweredOn(player);
        boolean wantOn = on != null ? on : !wasOn;
        if (wantOn == wasOn) return false;

        if (!wantOn) {
            boolean playing = playback.isPlaying();
            update(player, s -> s.withPlayback(s.playback().withPlayingAtPowerOff(playing)));
            boolean pauses = !settings(player).power().onResume().stopsOnPowerOff();
            if (playing && pauses) {
                // Pause client mid track — Perl: execute(["pause", 1, undef, 1]), the status without the popup
                playback.pause();
                statusShown(player, false, null, false);
            } else if (!(playback.isPaused() && pauses)) {
                // force stop here in case in some intermediate state (TRACKWAIT, BUFFERING, ...)
                stop(player, playback);
            }
            update(player, s -> s.withPower(s.power().withOn(false)));
            LOGGER.info("Power OFF for player {}", player.id());
        } else {
            boolean display = player.profile().display() != DeviceProfile.Display.NONE;
            update(player, s -> s.withPower(s.power().withOn(true)).withDisplay(display
                    ? s.display().withBrightness(s.display().brightness().poweredOn()) : s.display()));
            LOGGER.info("Power ON for player {}", player.id());
        }
        events.publishEvent(new PlayerEvent.PowerChanged(player.id(),wantOn));
        if (wantOn) powerOn(player, playback, noPlay);
        return true;
    }

    /**
     * What plays at power on, in Perl's order: Player::power resumes after powerOnResume (its Reset jumps to the start
     * of the playlist first), then Boom::power and Transporter::power play an input that is the current entry now
     * ("Start playing line in on power on, if line in was selected before"). The input also with noPlay: the Boom
     * and the Transporter call Player::power without it. Not at a reconnect (Perl: only power).
     */
    private void powerOn(Player player, Playback playback, boolean noPlay) {
        if (!noPlay) resumeOnPower(player, playback, false);
        if (player.profile().hasInputs() && playback.playsInput()) apply(player, new PlayerCommand.Play());
    }

    /**
     * Perl: Squeezebox::reconnect → Player::resumeOnPower($connect) — a player that is on connects again: as if it
     * were switched on. In the player's mailbox.
     *
     * @param connect the server did not know the player (new or forgotten): it goes on where it was forgotten
     */
    public void resumeOnPower(Player player, boolean connect) {
        player.playback().ifPresent(playback -> resumeOnPower(player, playback, connect));
    }

    /**
     * Perl: Player::resumeOnPower — after powerOnResume: Reset jumps to the start of the playlist, Play plays if it
     * played at power off; on a connect at the time it was forgotten (positionAtDisconnect)
     */
    private void resumeOnPower(Player player, Playback playback, boolean connect) {
        if (playback.isPlaying(false)) return;
        PlayerSettings settings = settings(player);
        PlayerSettings.PowerOnResume resume = settings.power().onResume();
        if (resume.resetsOnPowerOn()) apply(player, new PlayerCommand.Jump(0, false, true));
        // Perl: "play even if current playlist item is a remote url (bug 7426)"
        if (resume.playsOnPowerOn() && settings.playback().playingAtPowerOff() && playback.hasCurrentEntry()) {
            LOGGER.info("Resuming playback on power on for player {}", player.id());
            if (connect) {
                // Perl: playlist jump $index 1 0 { timeOffset => positionAtDisconnect }
                int index = playback.playingSongIndex();
                playback.jump(index);
                playback.play(index, new SeekData(settings.playback().positionAtDisconnect()));
                if (playback.modified()) playback.refresh(null);
                statusShown(player, true, null, true);
            } else {
                apply(player, new PlayerCommand.Play());
            }
        }
    }

    /**
     * Perl: sleepCommand — powers off after the time, the volume fades out over the last 60 s at most
     * (_sleepStartFade). Unlike Perl: a sleep that is cancelled or set anew while it fades brings the volume back
     * (Perl lets the fade go on).
     */
    private void sleep(Player player, Duration after) {
        double seconds = after.toMillis() / 1000.0;
        if (player.sleepFading()) fades.reset(player);
        if (seconds > 0) {
            double now = System.currentTimeMillis() / 1000.0;
            double fadeDuration = Math.min(seconds - 1, 60);

            PlayerMailbox mailbox = mailboxes.of(player.id());
            ScheduledFuture<?> powerOff = mailbox.schedule(() -> sleepPowerOff(player), after);
            ScheduledFuture<?> fade = mailbox.schedule(() -> fades.fade(player, -fadeDuration, null),
                    Duration.ofMillis((long) ((seconds - fadeDuration) * 1000)));
            // for some reason this is minutes...
            player.sleep(now + seconds, seconds / 60, powerOff, fade);
        } else {
            // finish canceling any sleep in progress
            player.cancelSleep();
        }
        events.publishEvent(new PlayerEvent.SleepChanged(player.id(),seconds > 0 ? after : Duration.ZERO));
    }

    /**
     * Perl: playlistJumpCommand — powers the player on (without resuming), +1 skips and +0 (or -1 of a single
     * entry) restarts the playing song; the position wraps around; the status for 2 s, its popup with the icon
     * fwd/rew; the new entry starts with the fade in (not the skip and the restart, like Perl); fadeIn null: none.
     * False in an empty playlist (Perl: count || return, not done). TODO Perl: the seek data.
     */
    private boolean jump(Player player, Playback playback, int index, boolean relative, boolean noPlay, Double fadeIn) {
        int count = playback.count();
        if (count == 0) return false;

        if (!poweredOn(player)) apply(player, new PlayerCommand.SetPower(true, true));

        boolean stopped = playback.isStopped();
        if (relative && !stopped) {
            Song playing = playback.playingSong();
            if (playing != null && playing.getHandler() != null && (index == 1 || index == -1 || index == 0)
                    && playing.getHandler().handleSkip(player.id(), playing.getItem().url(), index)) {
                statusShown(player, true, index == 1 ? IconStyle.FWD : IconStyle.REW, true);
                return true;
            }
            if (index == 0 || (count == 1 && index == -1)) {
                // User is trying to restart the current track
                playback.jumpToTime(0);
                statusShown(player, true, IconStyle.REW, true);
                return true;
            }
            if (index == 1) {
                // User is trying to skip to the next track
                playback.skip();
                statusShown(player, true, IconStyle.FWD, true);
                return true;
            }
        }
        int newIndex = Math.floorMod(relative ? playback.playingSongIndex() + index : index, count);

        if (noPlay && stopped) {
            playback.resetSongqueue(newIndex);
        } else {
            playback.jump(newIndex);
            playback.play(newIndex, fadeIn);
        }
        if (playback.modified()) playback.refresh(null);
        // if we're jumping +1/-1 in the index let squeezeplay know this showBriefly is to be styled accordingly
        IconStyle style = !relative ? null : index == -1 ? IconStyle.REW : index == 1 ? IconStyle.FWD : null;
        statusShown(player, true, style, true);
        return true;
    }

    /** Perl: playlistDeleteCommand — Playlist::removeTrack, the saved playlist counts as modified */
    private void delete(Playback playback, int index) {
        playback.remove(index, 0);
        playlistModified(playback);
    }

    /**
     * Perl: playlistZapCommand — the entry leaves the queue as by playlist delete (the listeners hear of that delete as
     * well) and is appended to the saved playlist, whose file is written with the playing entry as #CURTRACK
     */
    private void zap(Player player, Playback playback, PlayerCommand.Zap zap) {
        int index = zap.index() != null ? zap.index() : playback.playingSongIndex();
        QueueItem item = index >= 0 && index < playback.count() ? playback.item(index) : null;
        if (playback.count() > 0) run(player, new PlayerCommand.Delete(index));
        if (item != null) savedPlaylists.append(zap.playlist(), item.url(), playback.playingSongIndex());
    }

    /** Perl: playlistMoveCommand — Playlist::moveSong of one entry */
    private void move(Playback playback, int from, int to) {
        playback.move(from, to, 1);
        playlistModified(playback);
    }

    /** Perl: playlistClearCommand — stopAndClear */
    private void clear(Playback playback) {
        playback.stopAndClear();
        playback.touch();
        if (playback.modified()) playback.refresh(null);
    }

    /** Perl: playlistShuffleCommand — null cycles 0 → 1 → 2 → 0; the queue is reshuffled */
    private void setShuffle(Playback playback, Integer mode) {
        playback.shuffle(mode != null ? mode : (playback.shuffle() + 1) % 3);
        playback.reshuffle(false);
        playback.touch();
        if (playback.modified()) playback.refresh(null);
    }

    /** Perl: playlistRepeatCommand — null cycles 0 → 1 → 2 → 0 */
    private void setRepeat(Playback playback, Integer mode) {
        playback.repeat(mode != null ? mode : (playback.repeat() + 1) % 3);
    }

    /**
     * Perl: playlistXtracksCommand load (LIBRARY), playlistXitemCommand play/load/resume and _playlistXitem_load_done
     * (ITEM) — the differences of the two ways are described at {@link PlayerCommand.Load}; the jump with its fade in.
     */
    private void load(Player player, Playback playback, PlayerCommand.Load load) {
        boolean item = load.origin() == Origin.ITEM;

        // bug 14760 - just continue where we were if what we are about to play is the
        // same as the single thing we are already playing — with the fade in (Perl: playmode play/resume, $fadeIn)
        if (item && continuesTheOnlySong(playback, load)) {
            // Bug 16154: only leave it playing if it plays already
            play(player, playback, load.fadeIn());
            queueChanged(playback, load.origin());
            return;
        }

        playback.stopAndClear();
        playback.loaded(load.savedPlaylist());
        if (item) playback.modified(false);

        playback.add(load.items(), false);
        reshuffleAfterAdding(player, playback, load.origin(), true);

        if (item) {
            if (load.start() != null) jump(player, playback, load.start(), false, load.noPlay(), load.fadeIn());
        } else {
            Integer start = libraryStart(playback, load);
            jump(player, playback, start != null ? start : 0, false, false, load.fadeIn());

            // Reshuffle (again) to get playing song or album at start of list
            if (start != null && playback.shuffle() != 0) playback.reshuffle(false);
            playback.modified(false);
        }
        queueChanged(playback, load.origin());
    }

    /**
     * Perl: playlistXitemCommand, bug 14760 — the item is the one song of the queue and it plays (or is paused).
     * Unlike Perl: Perl compares only the first entry of a list of items and then drops the others; here a list
     * is always loaded.
     */
    private boolean continuesTheOnlySong(Playback playback, PlayerCommand.Load load) {
        if (load.noPlay() || load.items().size() != 1 || playback.count() != 1) return false;
        Song playing = playback.playingSong();
        return playing != null && playing.getItem().url().equals(load.items().getFirst().url());
    }

    /**
     * Perl: playlistXtracksCommand — the user may have stopped in the middle of a saved playlist - resume if we can
     * (bug 1582); bug 14662: playing a specific track while track shuffle is enabled will play another track, so the
     * entry becomes its position in the shuffled order.
     */
    private Integer libraryStart(Playback playback, PlayerCommand.Load load) {
        Track saved = load.savedPlaylist();
        Integer start = load.start();

        if (saved != null && saved.getContent_type() != null && saved.getContent_type().matches("ssp|m3u")) {
            if (start == null && playback.shuffle() == 0) start = savedPlaylistPosition.read(saved);
        } else if (start != null && playback.shuffle() != 0) {
            int position = playback.queue().shuffleList().indexOf(start);
            if (position >= 0) start = position;
        }
        return start;
    }

    /** The queue as in the snapshot, its position selected without playing (Perl: playlist resume … noplay:1) */
    private void restoreQueue(Player player, Playback playback, Playback.Snapshot snapshot) {
        playback.stopAndClear();
        playback.restore(snapshot);
        jump(player, playback, snapshot.index(), false, true, null);
        playback.touch();
    }

    /**
     * Perl: playlistSaveCommand — unless untitled: currentPlaylist, currentPlaylistUpdateTime,
     * currentPlaylistModified(0); playlistsRenameCommand (ifSameTracks) — the same if no playlist is loaded and the
     * track ids of the playlist joined by ':' are those of the queue
     */
    private boolean markSaved(Player player, Playback playback, Track playlist, boolean ifSameTracks) {
        if (ifSameTracks && (playback.loaded() != null || !sameTracks(playlist, playback))) return false;
        if (!savedPlaylists.untitled(playlist)) {
            playback.loaded(playlist);
            playback.touch();
            playback.modified(false);
        }
        events.publishEvent(new PlayerEvent.PlaylistSaved(player.id(),playlist.getId()));
        return true;
    }

    /** Perl: join(':', map { $_->id } @tracks) of the playlist eq that of the player's queue */
    private boolean sameTracks(Track playlist, Playback playback) {
        List<String> ids = savedPlaylists.tracks(playlist).stream().map(t -> String.valueOf(t.id())).toList();
        List<String> queue = playback.tracks().stream().map(t -> String.valueOf(t.getId())).toList();
        return ids.equals(queue);
    }

    /** Perl: playlistXtracksCommand add, playlistXitemCommand add/append (currentPlaylist($fixedPath) is no object) */
    private void add(Player player, Playback playback, List<QueueItem> items, Origin origin) {
        if (origin == Origin.ITEM) playback.loaded(null);
        playback.modified(true);
        playback.add(items, false);
        reshuffleAfterAdding(player, playback, origin, false);
        queueChanged(playback, origin);
    }

    /** Perl: playlistXtracksCommand insert, playlistXitemCommand insert/insertlist */
    private void insert(Playback playback, List<QueueItem> items, Origin origin) {
        playback.modified(true);
        playback.add(items, true);
        queueChanged(playback, origin);
    }

    /** Perl: playlistXtracksCommand delete — Playlist::removeMultipleTracks */
    private void remove(Playback playback, List<QueueItem> items) {
        playback.removeAll(items);
        playback.modified(true);
        queueChanged(playback, Origin.LIBRARY);
    }

    /**
     * Perl: the reshuffle after adding — playlistXtracksCommand keeps the playing song first unless it loads;
     * _playlistXitem_load_done only while it plays or is paused ("dont' keep current song on loading a playlist").
     */
    private void reshuffleAfterAdding(Player player, Playback playback, Origin origin, boolean load) {
        boolean keep = origin == Origin.LIBRARY
                ? !load
                : playback.isPlaying() || (poweredOn(player) && playback.isPaused());
        playback.reshuffle(!keep);
    }

    /**
     * The end of Load, Add, Insert and Remove — Perl: currentPlaylistUpdateTime; the ITEM way also refreshes the old
     * players' playlist screen if the queue is no longer the saved playlist (playlistXitemCommand_done).
     */
    private void queueChanged(Playback playback, Origin origin) {
        playback.touch();
        if (origin == Origin.ITEM && playback.modified()) playback.refresh(null);
    }

    /** Perl: currentPlaylistModified(1), currentPlaylistUpdateTime, refreshPlaylist */
    private void playlistModified(Playback playback) {
        playback.modified(true);
        playback.touch();
        playback.refresh(null);
    }

    /**
     * Perl: _sleepPowerOff — stop, power off, as requests of the user (executeRequest without a source): the listeners
     * hear of them, a sounding alarm ends
     */
    private void sleepPowerOff(Player player) {
        player.cancelSleep();
        run(player, new PlayerCommand.Stop());
        run(player, new PlayerCommand.SetPower(false, false));
    }
}
