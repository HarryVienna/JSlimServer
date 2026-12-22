package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.widget.ChoiceList;
import net.haraldkreuzer.jslimserver.screen.widget.Overlay;
import net.haraldkreuzer.jslimserver.screen.widget.Widgets;
import net.haraldkreuzer.jslimserver.core.slimproto.KnownServers;
import net.haraldkreuzer.jslimserver.core.slimproto.KnownServers.Server;
import net.haraldkreuzer.jslimserver.core.slimproto.ServerSwitch;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.DisplayParts;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The music source of a player with a display: the servers in the network, this one checked; choosing another one
 * sends the player there (Perl: MUSICSOURCE of Slim::Buttons::Settings — serverListInit, switchServer). Without the
 * entry of mysqueezebox.com.
 */
@Component
public class MusicSourceMenu {

    private static final String CHOICE = "INPUT.Choice";
    /** Perl: "we want to disconnect, but not immediately, because that makes the UI jerky" */
    static final Duration SWITCH_DELAY = Duration.ofSeconds(1);

    private final Widgets widgets;
    private final KnownServers servers;
    private final ServerSwitch serverSwitch;
    private final PlayerMailboxes mailboxes;
    private final Translations translations;

    public MusicSourceMenu(Widgets widgets, KnownServers servers, ServerSwitch serverSwitch,
                           PlayerMailboxes mailboxes, Translations translations) {
        this.widgets = widgets;
        this.servers = servers;
        this.serverSwitch = serverSwitch;
        this.mailboxes = mailboxes;
        this.translations = translations;
    }

    /** Perl: INPUT.Choice with the header and its count, the list of serverListInit, this server at first */
    public Screen screen(Player player) {
        ChoiceList<Server> list = widgets.choiceList(player, CHOICE, servers.all())
                .header(() -> translations.text(player.profile(), "MUSICSOURCE"))
                .count()
                .label(Server::name)
                .overlay(server -> servers.isSelf(server) ? Overlay.checkbox(true)
                        : Overlay.text(Display.of(player).map(display -> display.symbols("rightarrow")).orElse(null)))
                .initial(servers::isSelf);
        return list.onRight(server -> choose(player, list, server))
                .onPlay((server, arg) -> choose(player, list, server))
                .onAdd((server, arg) -> choose(player, list, server));
    }

    /**
     * Perl: switchServer — this server: a bump; another one: the message, and a second later, if the list is still
     * shown, the player goes there
     */
    private void choose(Player player, Screen list, Server server) {
        Display display = Display.of(player).orElse(null);
        if (servers.isSelf(server)) {
            if (display != null) display.bumpRight();
            return;
        }
        if (display != null) {
            display.showBriefly(DisplayParts.of(translations.text(player.profile(), "MUSICSOURCE"),
                    translations.text(player.profile(), "SQUEEZEBOX_SERVER_CONNECTING", server.name())), 0);
        }
        mailboxes.of(player.id()).schedule(() -> {
            // Perl: "don't disconnect unless we're still in this mode"
            if (ScreenStack.of(player).top().filter(list::equals).isEmpty()) return;
            serverSwitch.connect(player, server.address());
        }, SWITCH_DELAY);
    }
}
