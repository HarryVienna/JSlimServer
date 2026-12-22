package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What screen 2 of the Transporter shows while a screen is on top (Perl: Slim::Buttons::Common pushMode, popMode with
 * screen2active, pushpopScreen2, _periodicUpdate with lines2periodic)
 */
class ScreenStackScreen2Test {

    private static final Lines NOW_PLAYING = Lines.builder().line0("Paused").line1("Meds").build();

    private final Display display = mock(Display.class);
    private final ScreenStack stack = new ScreenStack(() -> Optional.of(display));
    private final List<Runnable> timers = new ArrayList<>();
    private boolean text = true;

    private record Named(String name, Screen2 screen2) implements Screen {
        @Override
        public boolean button(String function) {
            return false;
        }
    }

    @BeforeEach
    void setUp() {
        when(display.hasScreen2()).thenReturn(true);
        when(display.getUpdateMode()).thenReturn(0);
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        stack.mailbox(mailbox);
        stack.screen2Source(new Screen2Source() {
            @Override
            public boolean showsText() {
                return text;
            }

            @Override
            public Lines lines() {
                return NOW_PLAYING;
            }
        });
    }

    /** Perl: pushMode — a screen without screen 2 of its own gets Now Playing on it, with its first lines */
    @Test
    void aMenuGetsNowPlayingOnScreen2_withItsFirstLines() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        InOrder order = inOrder(display);
        order.verify(display).screen2WithNextUpdate(NOW_PLAYING);
        order.verify(display).drawPendingScreen2();

        // the next menu: already periodic, nothing new
        clearInvocations(display);
        stack.push(new Named("settings", Screen.Screen2.DEFAULT));
        verify(display, never()).screen2WithNextUpdate(any());
    }

    /** Perl: _periodicUpdate — Now Playing on screen 2 every second, also for a screen without updates */
    @Test
    void screen2IsUpdatedEverySecond() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        assertThat(timers).hasSize(1);
        timers.removeFirst().run();
        verify(display).updateScreen2(NOW_PLAYING, true);
        assertThat(timers).hasSize(1);                                  // the next second
    }

    /** Perl: screen2updateOK — a brief message on screen 1 lets the periodic screen 2 through */
    @Test
    void whileScreen1IsHeldOnlyScreen2updateOKLetsItThrough() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        when(display.getUpdateMode()).thenReturn(1);
        timers.removeFirst().run();
        verify(display, never()).updateScreen2(any(), eq(true));

        when(display.getScreen2updateOK()).thenReturn(true);
        timers.removeFirst().run();
        verify(display).updateScreen2(NOW_PLAYING, true);
    }

    /** Perl: 'inherit' — the volume keeps what screen 2 showed below; its own screen 2 — no periodic one */
    @Test
    void theVolumeInherits_NowPlayingDrawsItsOwn() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        stack.push(new Named("volume", Screen.Screen2.INHERIT));
        assertThat(timers).hasSize(2);                                  // the volume's screen 2 still periodic

        Named playlist = new Named("playlist", Screen.Screen2.OWN);
        clearInvocations(display);
        timers.clear();
        stack.push(playlist);
        verify(display, never()).screen2WithNextUpdate(any());
        assertThat(timers).isEmpty();                                   // Now Playing draws screen 2 itself
    }

    /** Perl: popModeRight with pushpopScreen2 — back from Now Playing to a menu, Now Playing goes to screen 2 */
    @Test
    void backFromNowPlayingScreen2GetsTheMenusNowPlaying() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        stack.push(new Named("playlist", Screen.Screen2.OWN));
        clearInvocations(display);
        stack.goBack();
        verify(display).screen2WithNextUpdate(NOW_PLAYING);
    }

    /** Perl: no extended text — nothing on screen 2; switched off, the pop clears it (update screen2 {}) */
    @Test
    void withoutExtendedTextNothing_switchedOffItIsCleared() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        stack.push(new Named("settings", Screen.Screen2.DEFAULT));
        text = false;
        clearInvocations(display);
        stack.goBack();
        verify(display).screen2WithNextUpdate(argThat(lines -> lines.line0 == null && lines.line1 == null
                && lines.center0 == null && lines.center1 == null));
    }

    /** Perl: updateScreen2Mode — extended text switched on: Now Playing at once (time + 0.05) and every second */
    @Test
    void switchedOnTheShownScreenGetsNowPlaying() {
        text = false;
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        assertThat(timers).isEmpty();
        assertThat(stack.screen2ShowsNowPlaying()).isFalse();

        text = true;
        stack.updateScreen2Mode();
        assertThat(stack.screen2ShowsNowPlaying()).isTrue();
        timers.removeFirst().run();
        verify(display).updateScreen2(NOW_PLAYING, true);
    }

    /** Perl: updateScreen2Mode — switched off: screen 2 is cleared, also under Now Playing's own screen 2 */
    @Test
    void switchedOffScreen2IsCleared() {
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        stack.push(new Named("playlist", Screen.Screen2.OWN));
        text = false;
        stack.updateScreen2Mode();
        verify(display).updateScreen2(argThat(lines -> lines.line0 == null && lines.line1 == null), eq(false));
        assertThat(stack.screen2ShowsNowPlaying()).isFalse();
    }

    /** A display without screen 2: the stack leaves it alone */
    @Test
    void aSqueezebox2HasNoScreen2() {
        when(display.hasScreen2()).thenReturn(false);
        stack.push(new Named("home", Screen.Screen2.DEFAULT));
        verify(display, never()).screen2WithNextUpdate(any());
        assertThat(timers).isEmpty();
    }
}
