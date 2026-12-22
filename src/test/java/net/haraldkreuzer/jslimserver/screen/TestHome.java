package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.player.Player;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** The home menu for tests: a mock that notes where the screens went (show, the menu functions) */
final class TestHome {

    private TestHome() {
    }

    static HomeScreens of(List<String> calls) {
        HomeScreens home = mock(HomeScreens.class);
        doAnswer(call -> {
            String item = call.getArgument(1);
            calls.add(item == null ? "home" : "home " + item);
            return null;
        }).when(home).show(any(Player.class), any());
        doAnswer(call -> {
            calls.add("menu " + call.getArgument(1));
            return true;
        }).when(home).function(any(Player.class), anyString());
        return home;
    }
}
