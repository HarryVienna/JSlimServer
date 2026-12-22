package net.haraldkreuzer.jslimserver.core.library;

/** An object of the library by id and name: an artist of an album or track, a genre of a track. */
public record Named(long id, String name) {
}
