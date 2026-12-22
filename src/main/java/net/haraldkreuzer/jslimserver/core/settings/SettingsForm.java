package net.haraldkreuzer.jslimserver.core.settings;

import java.util.Optional;

/**
 * The settings of an area as a form offers them to a user: the schema of its
 * record with only the fields the form has, their options and limits, and the title and help of the form, string
 * tokens. Values are read and written against this schema (SettingsValues), so a client cannot set what the form
 * does not offer.
 *
 * @param title the title of the form, also the heading of its fields that lie in no record within
 */
public record SettingsForm<T extends Record>(SettingsArea<T> area, String title, Optional<String> help,
                                              SettingsSchema schema) {
}
