package net.haraldkreuzer.jslimserver.core.settings;

import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Option;
import jakarta.validation.constraints.AssertTrue;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The texts of the settings of the core — the labels and help of their fields and the labels of the constants of their
 * enums — are in the strings files, in German and English (one source of the texts, the server's)
 */
public class SettingsTextsTest {

    @Test
    void everyLabelHelpAndConstantOfTheSettingsHasAGermanAndAnEnglishText() throws IOException {
        Map<String, Set<String>> languages = languagesByToken();
        Set<String> tokens = new TreeSet<>();
        collect(SettingsSchema.of(ServerSettings.class).fields(), tokens);
        collect(SettingsSchema.of(PlayerSettings.class).fields(), tokens);

        assertThat(tokens).hasSizeGreaterThan(100);
        Set<String> missing = new TreeSet<>();
        for (String token : tokens) {
            Set<String> of = languages.getOrDefault(token, Set.of());
            if (!of.contains("DE") || !of.contains("EN")) missing.add(token);
        }
        assertThat(missing).isEmpty();
    }

    @Test
    void theErrorsOfTheSettingsAreTokensWithTexts() throws IOException {
        Map<String, Set<String>> languages = languagesByToken();
        for (String token : List.of(SettingsValues.MIN, SettingsValues.MAX, SettingsValues.CHOICE,
                SettingsValues.PROTECTED, SettingsValues.UNKNOWN))
            assertThat(languages.get(token)).as(token).contains("DE", "EN");
    }

    /**
     * The rules of the records of every area — the server's, a player's, the alarms, the favorites, the plugins' — say
     * what is wrong as a token with a German and an English text, as the other errors of the settings
     */
    @Test
    void theRulesOfTheRecordsOfEveryAreaAreTokensWithTexts() throws Exception {
        Map<String, Set<String>> languages = languagesByToken();
        Set<Class<?>> types = new HashSet<>();
        for (SettingsArea<?> area : areas()) collectRecords(area.type(), types);
        assertThat(types).contains(ServerSettings.class, PlayerSettings.class);

        Map<String, String> rules = new TreeMap<>();
        for (Class<?> type : types) {
            for (Method method : type.getDeclaredMethods()) {
                AssertTrue rule = method.getAnnotation(AssertTrue.class);
                if (rule != null) rules.put(type.getSimpleName() + "." + method.getName(), rule.message());
            }
        }
        assertThat(rules).containsKeys("AlarmSettings.isEachAlarmOnce", "Favorite.isEntryOrFolder");
        rules.forEach((rule, message) -> {
            assertThat(message).as(rule).matches("SETTINGS_ERROR_[A-Z0-9_]+");
            assertThat(languages.get(message)).as(rule + " " + message).contains("DE", "EN");
        });
    }

    /**
     * the areas the server declares: the constants of type SettingsArea in its classes (those of the tests, which come
     * from another folder, left out)
     */
    private static List<SettingsArea<?>> areas() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return true;
            }
        };
        scanner.addIncludeFilter((reader, factory) -> true);
        URL server = ServerSettings.class.getProtectionDomain().getCodeSource().getLocation();
        List<SettingsArea<?>> areas = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("net.haraldkreuzer.jslimserver")) {
            Class<?> type = Class.forName(candidate.getBeanClassName(), false, SettingsTextsTest.class.getClassLoader());
            if (!server.equals(type.getProtectionDomain().getCodeSource().getLocation())) continue;
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && SettingsArea.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    areas.add((SettingsArea<?>) field.get(null));
                }
            }
        }
        return areas;
    }

    /** the record and the records within it, in its lists and optional values */
    private static void collectRecords(Type type, Set<Class<?>> records) {
        if (type instanceof ParameterizedType parameterized) {
            for (Type argument : parameterized.getActualTypeArguments()) collectRecords(argument, records);
        } else if (type instanceof Class<?> c && c.isRecord() && records.add(c)) {
            for (RecordComponent component : c.getRecordComponents())
                collectRecords(component.getGenericType(), records);
        }
    }

    /** the tokens of the fields a user sees: hidden ones and what lies below them are left out */
    private static void collect(List<FieldSchema> fields, Set<String> tokens) {
        for (FieldSchema field : fields) {
            if (field.hidden()) continue;
            field.label().ifPresent(tokens::add);
            field.help().ifPresent(tokens::add);
            FieldType type = field.type() instanceof FieldType.ListOf list ? list.element() : field.type();
            if (type instanceof FieldType.Choice choice) {
                for (Option option : choice.options())
                    option.label().ifPresent(label -> tokens.add(((SettingsSchema.Text.Token) label).token()));
            }
            if (type instanceof FieldType.Group group) collect(group.fields(), tokens);
        }
    }

    /** the languages of each token in the strings files (the format of the LMS's strings.txt) */
    public static Map<String, Set<String>> languagesByToken() throws IOException {
        Map<String, Set<String>> languages = new HashMap<>();
        for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath*:strings/**/*.txt")) {
            String token = null;
            for (String line : file.getContentAsString(StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (!Character.isWhitespace(line.charAt(0))) {
                    token = line.trim();
                } else if (token != null) {
                    String[] parts = line.trim().split("\t", 2);
                    languages.computeIfAbsent(token, t -> new HashSet<>()).add(parts[0]);
                }
            }
        }
        return languages;
    }
}
