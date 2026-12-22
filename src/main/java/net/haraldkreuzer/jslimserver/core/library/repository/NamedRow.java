package net.haraldkreuzer.jslimserver.core.library.repository;

/** One row of a library list query: id, name and sort name (genres, contributors). */
public record NamedRow(long id, String name, String namesort) {
}
