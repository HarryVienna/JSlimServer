package net.haraldkreuzer.jslimserver.core.library;

/** Whether the library is being scanned now (Perl: Slim::Music::Import->stillScanning); the scanner answers it. */
public interface LibraryScan {

    boolean scanning();
}
