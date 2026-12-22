package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Transition;

/** Perl: Slim::Buttons::Power — the empty power-off screen; play powers on and plays. */
final class OffScreen implements Screen {

    private final Player player;
    private final PlayerControl control;

    OffScreen(Player player, PlayerControl control) {
        this.player = player;
        this.control = control;
    }

    @Override
    public String name() {
        return PowerScreens.OFF;
    }

    /** Perl: setMode — empty lines (Perl also: visu [0]) */
    @Override
    public void entered(Move how) {
        draw();
    }

    /** Perl: modeParam('screen2', 'power') */
    @Override
    public Screen2 screen2() {
        return Screen2.OWN;
    }

    /** Perl: lines — { 'screen1' => {}, 'screen2' => {} } */
    @Override
    public void draw() {
        Display.of(player).ifPresent(display -> display.update(new Lines("", null, "", null, Transition.CUT)
                .toBuilder().screen2(Lines.empty()).build()));
    }

    /** Perl: 'play' => $client->execute(["power", 1]); $client->execute(["play"]) */
    @Override
    public boolean button(String function) {
        if (!function.equals("play")) return false;
        control.execute(player.id(), new PlayerCommand.SetPower(true, false));
        control.execute(player.id(), new PlayerCommand.Play());
        return true;
    }
}
