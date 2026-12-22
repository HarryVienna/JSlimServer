package net.haraldkreuzer.jslimserver.core.slimproto.display;

/**
 * grfe animation transition types — Perl: Slim::Display::Squeezebox2::drawFrameBuf()
 * Lowercase = push (new content enters from one side).
 * Uppercase = bump (current content briefly shifts and bounces back — rubber band).
 */
public enum Transition {
    // Push transitions — new screen slides in
    CUT        ('c'),  // instant update  — no animation
    PUSH_LEFT  ('r'),  // new frame enters from right — enter submenu / navigate right
    PUSH_RIGHT ('l'),  // new frame enters from left  — go back / navigate left
    PUSH_UP    ('u'),  // new frame enters from below — navigate down in list
    PUSH_DOWN  ('d'),  // new frame enters from above — navigate up in list

    // Bump transitions — current screen briefly jumps and bounces back (rubber band)
    BUMP_LEFT  ('L'),  // current screen bumps left  — can't go further left
    BUMP_RIGHT ('R'),  // current screen bumps right — can't go further right
    BUMP_UP    ('U'),  // current screen bumps up
    BUMP_DOWN  ('D');  // current screen bumps down

    public final byte code;

    Transition(char code) {
        this.code = (byte) code;
    }
}
