package net.haraldkreuzer.jslimserver.screen;

import net.haraldkreuzer.jslimserver.screen.runtime.Buttons;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.core.menu.PlayerSetting;
import net.haraldkreuzer.jslimserver.core.menu.settings.SaverChoices;
import net.haraldkreuzer.jslimserver.core.player.Player;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The screensavers there are (Perl: Slim::Buttons::Common addSaver, %savers): the {@link ScreenSaver} beans and the two
 * choices without a screen of their own. {@link ScreenSavers} puts them up; the settings menu offers them
 * ({@link SaverChoices}).
 */
@Component
public class ScreenSaverCatalog implements SaverChoices {

    /** Perl: addSaver('playlist', …, 'PLAY') — Now Playing itself, covered by the jump back screensaver */
    static final String PLAYLIST = "playlist";
    /** Perl: addSaver('nosaver', …, 'PLAY-IDLE-OFF') */
    static final String NOSAVER = "nosaver";

    private final ObjectProvider<ScreenSaver> beans;
    /** Made at the first use, when the savers (screens that need much of the core) are made */
    private volatile Map<String, ScreenSaver> savers;

    public ScreenSaverCatalog(ObjectProvider<ScreenSaver> beans) {
        this.beans = beans;
    }

    private Map<String, ScreenSaver> savers() {
        Map<String, ScreenSaver> all = savers;
        if (all == null) {
            all = new LinkedHashMap<>();
            for (ScreenSaver saver : beans.orderedStream().toList()) all.put(saver.id(), saver);
            all.put(PLAYLIST, ScreenSaver.choice(PLAYLIST, "SCREENSAVER_JUMP_TO_NOW_PLAYING",
                    EnumSet.of(ScreenSaver.Kind.PLAY)));
            all.put(NOSAVER, ScreenSaver.choice(NOSAVER, "SCREENSAVER_NONE",
                    EnumSet.of(ScreenSaver.Kind.PLAY, ScreenSaver.Kind.IDLE, ScreenSaver.Kind.OFF)));
            savers = all;
        }
        return all;
    }

    /** Perl: validSavers($client) — the savers of the kind the player may choose */
    public List<ScreenSaver> valid(Player player, ScreenSaver.Kind kind) {
        return savers().values().stream().filter(saver -> saver.kinds().contains(kind) && saver.validFor(player))
                .toList();
    }

    @Override
    public List<Saver> choices(Player player, PlayerSetting setting) {
        ScreenSaver.Kind kind = switch (setting) {
            case SAVER_PLAYING -> ScreenSaver.Kind.PLAY;
            case SAVER_STOPPED -> ScreenSaver.Kind.IDLE;
            case SAVER_OFF -> ScreenSaver.Kind.OFF;
            default -> ScreenSaver.Kind.ALARM;
        };
        return valid(player, kind).stream().map(saver -> new Saver(saver.id(), saver.nameToken())).toList();
    }

    /** The saver with the id, the value of a setting */
    Optional<ScreenSaver> get(String id) {
        return Optional.ofNullable(savers().get(id));
    }
}
