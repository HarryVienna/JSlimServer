package net.haraldkreuzer.jslimserver.core.menu;

/**
 * Common root of the menu item hierarchies in the core: {@link DisplayEntry} for info menus, {@link BrowseNode} for
 * library / search / favorites / plugin browse feeds, and {@link HomeEntry} for the display home and settings menus.
 * Each hierarchy is sealed on its own so renderers match exhaustively at compile time without invalid-type branches.
 */
public sealed interface MenuItem permits DisplayEntry, BrowseNode, HomeEntry {

    /** what the entry shows */
    MenuText title();

    /** Where a playable item goes in the play queue: at the end, next, or replacing the queue and playing */
    enum Placement { END, NEXT, PLAY }
}
