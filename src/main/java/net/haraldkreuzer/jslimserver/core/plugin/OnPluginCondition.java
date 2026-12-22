package net.haraldkreuzer.jslimserver.core.plugin;

import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * On or off as in {@code plugins} of {@code <prefs>/server.yaml}, with the rule of {@link ServerSettings.Plugins#on}.
 * The conditions are evaluated while the beans are declared, before the settings store exists: the file is read once
 * per context startup with the store's own loading ({@link SettingsStore#loadBeforeStart}), so a file the store refuses
 * in part gives the same plugins here and in {@link Plugins#active}. Without a prefs folder every plugin has its
 * default.
 */
class OnPluginCondition implements Condition {

    /** Cached per Spring Environment (context startup) and prefs path so server.yaml and ValidatorFactory load once */
    private static final Map<Environment, Map<Path, ServerSettings.Plugins>> CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Map<String, Object> attributes = metadata.getAnnotationAttributes(ConditionalOnPlugin.class.getName());
        if (attributes == null) return true;
        String id = (String) attributes.get("value");
        boolean byDefault = (Boolean) attributes.get("enabledByDefault");
        String prefsDir = context.getEnvironment().getProperty("jslimserver.prefs-dir");
        if (prefsDir == null) return byDefault;
        Path dir = Path.of(prefsDir).toAbsolutePath().normalize();
        Map<Path, ServerSettings.Plugins> byDir = CACHE.computeIfAbsent(
                context.getEnvironment(), _ -> new ConcurrentHashMap<>());
        ServerSettings.Plugins plugins = byDir.computeIfAbsent(
                dir, path -> SettingsStore.loadBeforeStart(path, ServerSettings.AREA).plugins());
        return plugins.on(id, byDefault);
    }
}
