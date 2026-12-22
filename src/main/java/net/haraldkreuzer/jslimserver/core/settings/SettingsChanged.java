package net.haraldkreuzer.jslimserver.core.settings;

import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import org.springframework.core.ResolvableType;
import org.springframework.core.ResolvableTypeProvider;

/**
 * Settings of an area changed (Perl: the change handlers of Slim::Utils::Prefs), published by {@link SettingsStore}
 * with the old and the new values. Listeners compare the parts they care about; a listener for
 * {@code SettingsChanged.Global<ServerSettings>} or {@code SettingsChanged.PerPlayer<PlayerSettings>} gets only that
 * area.
 */
public sealed interface SettingsChanged<T extends Record> extends ResolvableTypeProvider {

    T before();

    T after();

    /** Settings of the server or of a plugin changed */
    record Global<T extends Record>(SettingsArea.Global<T> area, T before, T after) implements SettingsChanged<T> {

        @Override
        public ResolvableType getResolvableType() {
            return ResolvableType.forClassWithGenerics(Global.class, area.type());
        }
    }

    /** Settings of a player changed (Perl: the change handlers for client prefs) */
    record PerPlayer<T extends Record>(PlayerId playerId, SettingsArea.PerPlayer<T> area, T before, T after)
            implements SettingsChanged<T> {

        @Override
        public ResolvableType getResolvableType() {
            return ResolvableType.forClassWithGenerics(PerPlayer.class, area.type());
        }
    }
}
