package net.haraldkreuzer.jslimserver.control.dispatch;

import net.haraldkreuzer.jslimserver.core.i18n.Translations;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldSchema;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.FieldType;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Option;
import net.haraldkreuzer.jslimserver.core.settings.SettingsSchema.Text;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues.Problem;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A settings schema in the wire form of {@code pluginsettings schema} and {@code settings schema}: one map per field with key, label, help, type and what the type adds; texts in the
 * current language (the request's). The errors of a {@code set} as texts.
 */
@Component
public class SettingsSchemaJson {

    private final Translations translations;

    public SettingsSchemaJson(Translations translations) {
        this.translations = translations;
    }

    /** The fields as a client sees them; hidden ones are left out. A secret parameter of an action is "password". */
    public List<Map<String, Object>> fields(List<FieldSchema> fields, boolean parameters) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (FieldSchema field : fields) {
            if (field.hidden()) continue;
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", field.key());
            entry.put("label", field.label().map(translations::text).orElse(field.key()));
            field.help().ifPresent(help -> entry.put("help", translations.text(help)));
            if (field.secret()) entry.put("type", parameters ? "password" : "secret");
            else type(entry, field.type(), parameters);
            if (field.optional()) entry.put("optional", 1);
            field.none().ifPresent(none -> entry.put("none", translations.text(none)));
            if (!field.options().isEmpty()) entry.put("options", options(field.options()));
            field.choicesFrom().ifPresent(path -> {
                entry.put("type", "choice");
                entry.put("choicesFrom", path);
            });
            field.changedBy().ifPresent(actions -> {
                entry.put("readonly", 1);
                entry.put("add", actions.add());
                entry.put("remove", actions.remove());
            });
            out.add(entry);
        }
        return out;
    }

    /** The errors of the fields as texts */
    public Map<String, String> errors(Map<String, Problem> problems) {
        Map<String, String> texts = new LinkedHashMap<>();
        problems.forEach((key, problem) -> texts.put(key, translations.text(problem.token(), problem.args().toArray())));
        return texts;
    }

    private void type(Map<String, Object> entry, FieldType type, boolean parameters) {
        switch (type) {
            case FieldType.Bool b -> entry.put("type", "boolean");
            case FieldType.Text text -> {
                entry.put("type", "string");
                if (text.required()) entry.put("required", 1);
                text.pattern().ifPresent(pattern -> entry.put("pattern", pattern));
                text.maxLength().ifPresent(max -> entry.put("maxLength", max));
            }
            case FieldType.Number number -> {
                entry.put("type", number.integral() ? "integer" : "number");
                number.min().ifPresent(min -> entry.put("min", min));
                number.max().ifPresent(max -> entry.put("max", max));
            }
            case FieldType.Choice choice -> {
                entry.put("type", "choice");
                entry.put("choices", choice.values());
                // the labels of the constants, where the enum has them
                if (choice.options().stream().anyMatch(option -> option.label().isPresent()))
                    entry.put("options", options(choice.options()));
            }
            case FieldType.TimeOfDay t -> entry.put("type", "time");
            case FieldType.Date d -> entry.put("type", "date");
            case FieldType.Timestamp t -> entry.put("type", "timestamp");
            case FieldType.DurationValue duration -> {
                entry.put("type", "duration");
                entry.put("unit", duration.unit().name().toLowerCase(Locale.ROOT));
                duration.min().ifPresent(min -> entry.put("min", min));
                duration.max().ifPresent(max -> entry.put("max", max));
            }
            case FieldType.PathValue p -> entry.put("type", "path");
            case FieldType.Id i -> entry.put("type", "id");
            case FieldType.ListOf list -> {
                entry.put("type", "list");
                Map<String, Object> items = new LinkedHashMap<>();
                type(items, list.element(), parameters);
                entry.put("items", items);
                if (list.unique()) entry.put("unique", 1);
            }
            case FieldType.Group group -> {
                entry.put("type", "record");
                entry.put("name", group.name());
                entry.put("fields", fields(group.fields(), parameters));
            }
            case FieldType.SameAs same -> {
                entry.put("type", "record");
                entry.put("sameAs", same.name());
            }
        }
    }

    /** value and label of each option; without a label the value is shown */
    private List<Map<String, Object>> options(List<Option> options) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Option option : options) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("value", option.value());
            entry.put("label", option.label().map(this::text).orElse(option.value()));
            out.add(entry);
        }
        return out;
    }

    private String text(Text text) {
        return switch (text) {
            case Text.Token token -> translations.text(token.token());
            case Text.Literal literal -> literal.text();
        };
    }
}
