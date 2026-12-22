package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.KnobLists;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen2Source;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.connect.ScreenSession;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.slimproto.ClientFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import org.springframework.stereotype.Component;

/**
 * Connects SlimProto player lifecycle callbacks ({@link ScreenSession}) to the player's display screen stack,
 * button handling, power screens, and screensavers.
 */
@Component
public class ScreenSessionAdapter implements ScreenSession {

    private final Buttons buttons;
    private final NowPlaying nowPlaying;
    private final PowerScreens powerScreens;
    private final ScreenSavers screenSavers;

    public ScreenSessionAdapter(Buttons buttons, NowPlaying nowPlaying, PowerScreens powerScreens,
                                ScreenSavers screenSavers) {
        this.buttons = buttons;
        this.nowPlaying = nowPlaying;
        this.powerScreens = powerScreens;
        this.screenSavers = screenSavers;
    }

    @Override
    public void attach(Player player, Display display, PlayerMailbox mailbox) {
        ScreenStack stack = ScreenStack.of(player);
        display.shows(stack);
        stack.mailbox(mailbox);
        // Perl: Transporter::init — lines2periodic, Now Playing on screen 2
        stack.screen2Source(nowPlaying.screen2Source(player));
    }

    @Override
    public void connected(Player player, boolean poweredOn) {
        // Perl: Slim::Hardware::IR::initClient at the client's init
        buttons.connected(player);
        if (ScreenStack.of(player).top().isEmpty()) powerScreens.show(player, poweredOn);
        // Perl: Squeezebox::reconnect — (re)connecting counts as activity
        screenSavers.connected(player);
    }

    @Override
    public void reconnected(Player player) {
        if (player.profile().has(DeviceProfile.Feature.KNOB)) KnobLists.newList(player);
    }

    @Override
    public void receivedInput(Player player, ClientFrame frame) {
        buttons.received(player, frame);
    }
}
