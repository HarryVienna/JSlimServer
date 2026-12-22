package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.IrState;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.favorites.PlayerPresets;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestProtocols;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerStatus;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.queue.QueueItem;
import net.haraldkreuzer.jslimserver.core.queue.RemoteEntry;
import net.haraldkreuzer.jslimserver.core.queue.UrlItems;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Popup;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The presets on the buttons (Perl: Common 'playPreset', 'preset', 'favorites' addN; Client::setPreset) */
class PresetsTest {

    private static final Translations TEXTS = TestTexts.TRANSLATIONS;

    private static final PlayerId ID = PlayerId.of("00:04:20:1f:67:9a");
    private static final String LOGO = "http://radio/logo.png";

    private final Players players = new Players();
    private final PlayerSettingsService settingsService = mock(PlayerSettingsService.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final UrlItems urlItems = mock(UrlItems.class);
    private final NowPlaying nowPlaying = mock(NowPlaying.class);
    private final Buttons buttons = mock(Buttons.class);
    private final Display display = mock(Display.class);
    /** what was posted to the player's mailbox, not yet run */
    private final List<Runnable> posted = new ArrayList<>();
    private final PlayerMailbox mailbox = mock(PlayerMailbox.class);
    private final Presets presets;
    private final Player player;
    private PlayerSettings settings;

    @SuppressWarnings("unchecked")
    PresetsTest() {
        doAnswer(call -> posted.add(call.getArgument(0))).when(mailbox).post(any());
        PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        presets = new Presets(settingsService, control, urlItems, nowPlaying, mailboxes, buttons, TestTexts.TRANSLATIONS,
                TestProtocols.HANDLERS, new PlayerPresets(settingsService, TestProtocols.HANDLERS));

        player = players.connect(ID, TestDevice.silent(), DeviceProfiles.of(10, 60, ID, ""), "60");
        TestDisplays.attach(player, display);
        settings = PlayerSettings.defaults(player.profile()).withPresets(List.of(
                new PlayerSettings.Preset(3, "http://radio", "Radio", UrlKind.AUDIO, Optional.empty(),
                        Optional.of(LOGO))));
        when(settingsService.get(PlayerSettings.AREA, ID)).thenAnswer(call -> settings);
        when(settingsService.update(eq(PlayerSettings.AREA), eq(ID), any())).thenAnswer(call -> {
            settings = ((UnaryOperator<PlayerSettings>) call.getArgument(2)).apply(settings);
            return settings;
        });
        when(nowPlaying.currentSongLines(player)).thenReturn(new Lines("Now", null, "Song", null, Transition.CUT));
    }

    private static Screen showing(Optional<Playable> item) {
        return new Screen() {
            @Override
            public String name() {
                return "list";
            }

            @Override
            public boolean button(String function) {
                return false;
            }

            @Override
            public Optional<Playable> item() {
                return item;
            }
        };
    }

    @Test
    void aPresetPlaysItsUrl_withItsLogo_thePlayingSongBriefly_andAPopupForSqueezePlay() {
        List<QueueItem> items = List.of(new RemoteEntry("http://radio", "Radio", LOGO, 0));
        when(urlItems.of("http://radio", "Radio", LOGO)).thenReturn(items);
        Popup status = new Popup.Status("Stopped", null, PlayerStatus.Mode.STOP, null, false);
        when(nowPlaying.currentSongPopup(player, null)).thenReturn(status);
        presets.play(player, 3);
        verify(control).execute(ID,new PlayerCommand.Load(items, 0, null, false, PlayerCommand.Origin.ITEM));
        // Perl: showBriefly(currentSongLines) — the lines of Now Playing with its popup
        verify(display).showBriefly(any(Lines.class), eq(Brief.of(Duration.ofSeconds(1)).withPopup(status)));
        ArgumentCaptor<DisplayParts> popup = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(popup.capture(), eq(0));
        assertThat(popup.getValue().popup).isEqualTo(new Popup.Play(List.of(TEXTS.text("PRESET", 3), "Radio")));
    }

    @Test
    void anUndefinedPreset_zeroIsTheTenth() {
        presets.play(player, 0);
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().line).containsExactly(TEXTS.text("PRESETS_NOT_DEFINED", 10));
        verify(control, never()).execute(any(), any());
    }

    /** the message "Preset N (hold to save)" of a held number key, and its brief */
    private Brief holdMessage(int num) {
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0).isEqualTo(TEXTS.text("PRESET_HOLD_TO_SAVE", num));
        assertThat(brief.getValue().duration()).isEqualTo(Duration.ofSeconds(5));
        assertThat(brief.getValue().done()).isNotNull();
        return brief.getValue();
    }

    @Test
    void holdingANumberKey_releasedEarlyItPlays() {
        presets.hold(player, "3");
        Brief brief = holdMessage(3);

        IrState.of(player).setStartHold(10);
        IrState.of(player).setLastTime(12);
        presets.hold(player, "release3");
        verify(buttons).press(player, "playPreset_3", 12.0, null, true);

        // the message of the playing preset ends the hold message: its callback runs, the key is no longer held
        brief.done().run();
        assertThat(posted).isEmpty();
        verify(buttons, never()).press(eq(player), eq("favorites_add3"), anyDouble(), any(), anyBoolean());
    }

    @Test
    void holdingANumberKey_heldFiveSecondsItSaves_afterTheMessageEnded() {
        presets.hold(player, "3");
        Brief brief = holdMessage(3);

        IrState.of(player).setStartHold(10);
        IrState.of(player).setLastTime(16);
        brief.done().run();
        // Perl: on a timer, after the showBriefly has ended
        verify(buttons, never()).press(eq(player), eq("favorites_add3"), anyDouble(), any(), anyBoolean());
        assertThat(posted).hasSize(1);
        posted.getFirst().run();
        verify(buttons).press(player, "favorites_add3", 16.0, null, true);
    }

    /**
     * A short press, then another key held long — the check of the hold message belongs to that message, not to
     * whatever key is held 5 seconds later: the message ended when the preset played, nothing is saved
     */
    @Test
    void aShortPress_thenAnotherKeyHeldLong_savesNothing() {
        presets.hold(player, "3");
        Brief brief = holdMessage(3);
        IrState.of(player).setStartHold(10);
        IrState.of(player).setLastTime(10.2);
        presets.hold(player, "release3");
        brief.done().run();     // ended by the message of the playing preset

        // another key held 6 seconds: no timer of the hold message is left to see it
        IrState.of(player).setStartHold(11);
        IrState.of(player).setLastTime(17);
        verify(mailbox, never()).schedule(any(), any());
        assertThat(posted).isEmpty();
        verify(buttons, never()).press(eq(player), eq("favorites_add3"), anyDouble(), any(), anyBoolean());
    }

    @Test
    void saveTakesWhatTheScreenHasSelected_withItsPicture() {
        ScreenStack.of(player).push(showing(Optional.of(new Playable("http://pod", "Pod", UrlKind.LINK,
                Optional.of("Parser"), Optional.of("http://pod/cover.jpg")))));
        presets.save(player, 2);
        assertThat(settings.presets()).extracting(PlayerSettings.Preset::slot).containsExactly(2, 3);
        assertThat(settings.presets().getFirst()).isEqualTo(new PlayerSettings.Preset(2, "http://pod", "Pod",
                UrlKind.LINK, Optional.of("Parser"), Optional.of("http://pod/cover.jpg")));
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display, atLeastOnce()).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().line).containsExactly(TEXTS.text("PRESET_ADDING", 2), "Pod");
    }

    /** Unlike Perl: nothing selected (screensaver, a settings menu, Now Playing in the home menu) — the playing song */
    @Test
    void withoutASelectedItemThePlayingSongIsSaved() {
        ScreenStack.of(player).push(showing(Optional.empty()));
        when(nowPlaying.playingSong(player)).thenReturn(Optional.of(Playable.audio("http://radio", "Radio",
                Optional.of(LOGO))));
        presets.save(player, 2);
        assertThat(settings.presets().getFirst()).isEqualTo(
                new PlayerSettings.Preset(2, "http://radio", "Radio", UrlKind.AUDIO, Optional.empty(), Optional.of(LOGO)));
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display, atLeastOnce()).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().line).containsExactly(TEXTS.text("PRESET_ADDING", 2), "Radio");
    }

    /**
     * Perl: Jive jiveFavoritesCommand set_preset — what a controller chose becomes the preset, by the same rule; the
     * message is only a popup for the controller (Perl: showBriefly with jive, no lines)
     */
    @Test
    void saveWhatAControllerChose_withAPopup() {
        presets.save(player, 4, new Playable("http://swr3", "SWR3", UrlKind.AUDIO, Optional.empty(),
                Optional.of(LOGO)));

        assertThat(settings.presets()).contains(new PlayerSettings.Preset(4, "http://swr3", "SWR3", UrlKind.AUDIO,
                Optional.empty(), Optional.of(LOGO)));
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().popup)
                .isEqualTo(new Popup.Play(List.of(TEXTS.text("PRESET_ADDING", 4), "SWR3")));
    }

    @Test
    void withoutASelectedItemAndNothingPlayingNothingIsSaved() {
        ScreenStack.of(player).push(showing(Optional.empty()));
        when(nowPlaying.playingSong(player)).thenReturn(Optional.empty());
        presets.save(player, 2);
        assertThat(settings.presets()).hasSize(1);
        verify(settingsService, never()).update(any(), any(), any());
    }

    @Test
    void savingAPresetResolvesProtocolBookmarkAtTheStorageBoundaryAndShowsStoredTitle() {
        var protocols = mock(net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers.class);
        when(protocols.bookmark("spotifyconnect://p1")).thenReturn(Optional.of(
                new net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler.Bookmark(
                        "spotify:playlist:abc", "Discover Weekly", "https://i.scdn.co/cover")));
        Presets withBookmark = new Presets(settingsService, control, urlItems, nowPlaying,
                mock(PlayerMailboxes.class), buttons, TestTexts.TRANSLATIONS, protocols,
                new PlayerPresets(settingsService, protocols));

        withBookmark.save(player, 5, Playable.audio("spotifyconnect://p1", "Current Song"));

        assertThat(settings.presets()).contains(new PlayerSettings.Preset(5, "spotify:playlist:abc",
                "Discover Weekly", UrlKind.AUDIO, Optional.empty(), Optional.of("https://i.scdn.co/cover")));
        ArgumentCaptor<DisplayParts> parts = ArgumentCaptor.forClass(DisplayParts.class);
        verify(display).showBriefly(parts.capture(), eq(0));
        assertThat(parts.getValue().popup)
                .isEqualTo(new Popup.Play(List.of(TEXTS.text("PRESET_ADDING", 5), "Discover Weekly")));
    }
}
