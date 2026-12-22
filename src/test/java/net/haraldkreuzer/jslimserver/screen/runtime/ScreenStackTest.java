package net.haraldkreuzer.jslimserver.screen.runtime;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The screens of a player (Perl: Slim::Buttons::Common pushMode, popMode, setMode, the periodic updates) */
class ScreenStackTest {

    private final List<String> calls = new ArrayList<>();
    private final ScreenStack stack = new ScreenStack(Optional::empty);

    private class Noting implements Screen {
        final String name;
        Duration interval = Duration.ZERO;

        Noting(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public void entered(Move how) {
            calls.add(name + " entered " + how);
        }

        @Override
        public void left(Move how) {
            calls.add(name + " left " + how);
        }

        @Override
        public boolean button(String function) {
            if (!function.startsWith(name)) return false;
            calls.add(name + " " + function);
            return true;
        }

        @Override
        public Duration updateInterval() {
            return interval;
        }

        @Override
        public void draw() {
            calls.add(name + " drawn");
        }
    }

    @Test
    void pushLeavesTheShownOneAndEntersTheNew() {
        stack.push(new Noting("home"));
        stack.push(new Noting("settings"));
        assertThat(calls).containsExactly("home entered PUSH", "home left PUSH", "settings entered PUSH");
        assertThat(stack.mode()).isEqualTo("settings");
        assertThat(stack.callerMode()).contains("home");
    }

    @Test
    void popDoesNotEnterTheOneBelow_goBackDoes() {
        stack.push(new Noting("home"));
        stack.push(new Noting("settings"));
        stack.push(new Noting("alarm"));
        calls.clear();

        assertThat(stack.pop()).map(Screen::name).contains("alarm");
        assertThat(calls).containsExactly("alarm left POP");

        calls.clear();
        assertThat(stack.goBack()).map(Screen::name).contains("home");
        assertThat(calls).containsExactly("settings left POP", "home entered POP");
    }

    @Test
    void setEmptiesTheStack() {
        stack.push(new Noting("home"));
        stack.push(new Noting("settings"));
        stack.set(new Noting("off"));
        assertThat(stack.all()).extracting(Screen::name).containsExactly("off");
    }

    @Test
    void aScreenThatFailsToEnterIsNotPushed() {
        stack.push(new Noting("home"));
        stack.push(new Noting("broken") {
            @Override
            public void entered(Move how) {
                throw new IllegalStateException("no");
            }
        });
        assertThat(stack.mode()).isEqualTo("home");
    }

    @Test
    void aFunctionRunsInTheScreenOfThatName_elseNowhere() {
        stack.push(new Noting("home"));
        stack.push(new Noting("INPUT.List"));

        assertThat(stack.execute("INPUT.List", "INPUT.List_down")).isTrue();
        assertThat(stack.execute("home", "home_play")).isTrue();
        assertThat(stack.execute("missing", "missing_power")).isFalse();
        assertThat(stack.execute("home", "unknown")).isFalse();
        assertThat(calls).endsWith("INPUT.List INPUT.List_down", "home home_play");
    }

    @Test
    void theShownScreenIsRedrawnPeriodicallyInTheMailbox() {
        List<Runnable> timers = new ArrayList<>();
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        stack.mailbox(mailbox);
        Noting clock = new Noting("clock");
        clock.interval = Duration.ofSeconds(1);
        stack.push(clock);
        calls.clear();

        timers.removeFirst().run();
        assertThat(calls).containsExactly("clock drawn");
        assertThat(timers).hasSize(1);   // the next update

        // another screen on top: the clock's pending update does nothing
        stack.push(new Noting("menu"));
        calls.clear();
        timers.removeFirst().run();
        assertThat(calls).isEmpty();
        assertThat(timers).isEmpty();
    }

    /** Perl: pushMode's startPeriodicUpdates is for the mode on top after entering — home pushes its list there */
    @Test
    void theUpdatesAreForTheScreenOnTopAfterEntering() {
        List<Runnable> timers = new ArrayList<>();
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        when(mailbox.schedule(any(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        stack.mailbox(mailbox);
        Noting list = new Noting("list");
        list.interval = Duration.ofSeconds(1);
        Noting home = new Noting("home") {
            @Override
            public void entered(Move how) {
                stack.push(list);
            }
        };
        stack.push(home);
        calls.clear();
        timers.getLast().run();
        assertThat(calls).containsExactly("list drawn");
    }
}
