package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The two screens of the Transporter (Perl: Slim::Display::Transporter — updateScreen at offset 0 and 640,
 * pushBumpAnimate over both screens, scrollHeader; Display::update with screen2 and $s2periodic, showBriefly with
 * screen2updateOK and returnOldDisplay). The frames go to a list instead of a socket.
 */
class TransporterDisplayTest {

    private static final String LONG = "The quick brown fox jumps over the lazy dog and keeps on running far beyond";
    private static final int SCREEN_BYTES = 320 * 4;

    private final List<DeviceFrame> frames = new ArrayList<>();
    private TransporterDisplay display;

    /** runs the steps of the display as they run when the player plays: in its mailbox */
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();

    @AfterEach
    void stopMailboxes() {
        mailboxes.shutdown();
    }

    private void inMailbox(Runnable step) {
        mailboxes.of(DisplayContexts.ID).run(step);
    }

    @BeforeEach
    void setUp() {
        // a Transporter that scrolls itself (Perl: hasScrolling from revision 85)
        display = new TransporterDisplay(DisplayContexts.of(
                DeviceProfiles.of(5, 85, DisplayContexts.ID, ""), frames::add));
    }

    private static Lines screen1(String line0, String line1) {
        return Lines.builder().line0(line0).line1(line1).build();
    }

    private static Lines withScreen2(String line0, String line1, Lines screen2) {
        return screen1(line0, line1).toBuilder().screen2(screen2).build();
    }

    @Test
    void theLinesOfScreen2GoToOffset640() {
        Lines second = screen1("Meds", "Placebo");
        inMailbox(() -> display.update(withScreen2("Now Playing", "Song", second)));

        List<byte[]> grfe = all("grfe");
        assertEquals(2, grfe.size());
        assertEquals(0, offset(grfe.get(0)));
        assertEquals(640, offset(grfe.get(1)));
        assertArrayEquals(display.renderer().render(second, "graphic-320x32", "standard", 320).bits(),
                bits(grfe.get(1)));
    }

    /** Perl: a display hash without screen2 leaves screen 2 as it is; the same screen 2 is not sent again */
    @Test
    void withoutScreen2ItStays_theSameScreen2IsNotSentAgain() {
        inMailbox(() -> display.update(withScreen2("Now Playing", "Song", screen1("Meds", "Placebo"))));
        frames.clear();
        inMailbox(() -> display.update(screen1("Home", "Settings")));
        assertEquals(List.of(0), offsets());

        frames.clear();
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Meds", "Placebo"))));
        assertEquals(List.of(), offsets());
    }

    /** Perl: update({ screen2 => {} }) clears screen 2, screen 1 stays */
    @Test
    void anUpdateOfScreen2AloneLeavesScreen1() {
        inMailbox(() -> display.update(withScreen2("Now Playing", "Song", screen1("Meds", "Placebo"))));
        frames.clear();
        inMailbox(() -> display.updateScreen2(Lines.empty(), false));
        assertEquals(List.of(640), offsets());
        assertArrayEquals(new byte[SCREEN_BYTES], bits(last("grfe")));
    }

    /** Perl: Transporter::pushBumpAnimate — both screens changed: one frame over both at offset 0 */
    @Test
    void aPushOfBothScreensIsOneFrame() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Meds", "Placebo"))));
        frames.clear();
        Lines next = withScreen2("Settings", "Audio", screen1("Now Playing", "Song")).toBuilder()
                .transition(Transition.PUSH_LEFT).build();
        inMailbox(() -> display.update(next));

        byte[] grfe = last("grfe");
        assertEquals(1, count("grfe"));
        assertEquals(0, offset(grfe));
        assertEquals('r', grfe[2]);                                     // Perl: pushLeft is 'r'
        assertEquals(2 * SCREEN_BYTES, bits(grfe).length);
        assertArrayEquals(display.renderer().render(next.screen2, "graphic-320x32", "standard", 320).bits(),
                Arrays.copyOfRange(bits(grfe), SCREEN_BYTES, 2 * SCREEN_BYTES));
    }

    /** Perl: a push of screen 1 only lets the periodic updates of screen 2 through (screen2updateOK) */
    @Test
    void aPushOfScreen1LetsThePeriodicScreen2Through() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Meds", "Placebo"))));
        inMailbox(() -> display.update(screen1("Settings", "Audio").toBuilder().transition(Transition.PUSH_LEFT).build()));
        assertEquals(List.of(0, 640, 0), offsets());
        assertEquals(1, display.getUpdateMode());

        frames.clear();
        inMailbox(() -> display.updateScreen2(screen1("Meds", "Placebo 0:31"), true));
        assertEquals(List.of(640), offsets());
        assertEquals(1, display.getAnimateState());                    // the push goes on
    }

    /** Perl: showBriefly with screen 2 — the screen 2 of before comes back after the message (returnOldDisplay) */
    @Test
    void aBriefMessageOnScreen2GivesItBack() {
        Lines before = screen1("Meds", "Placebo");
        inMailbox(() -> display.update(withScreen2("Home", "Settings", before)));
        inMailbox(() -> display.showBriefly(withScreen2("Welcome", "Free your music", Lines.empty()), brief().withBlockUpdate(true)));
        assertArrayEquals(new byte[SCREEN_BYTES], bits(last("grfe", 640)));

        frames.clear();
        inMailbox(() -> display.endAnimation());                                         // the update after it: screen 1 of the mode
        inMailbox(() -> display.update(screen1("Home", "Settings")));
        assertArrayEquals(display.renderer().render(before, "graphic-320x32", "standard", 320).bits(),
                bits(last("grfe", 640)));
    }

    /** Perl: the next lines bring their own screen 2 — the old one does not come back */
    @Test
    void theNextScreen2WinsOverTheOneOfBefore() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Meds", "Placebo"))));
        inMailbox(() -> display.showBriefly(withScreen2("Welcome", "Free your music", Lines.empty()), brief()));
        frames.clear();
        Lines own = screen1("Album", "Artist");
        inMailbox(() -> display.update(withScreen2("Now Playing", "Song", own)));
        assertEquals(1, count640());
        assertArrayEquals(display.renderer().render(own, "graphic-320x32", "standard", 320).bits(),
                bits(last("grfe", 640)));
    }

    /** Perl: showBriefly({ screen2 => $parts }) — on screen 2 alone, screen 1 stays; then screen 2 of before */
    @Test
    void aMessageOnScreen2AloneLeavesScreen1() {
        Lines before = screen1("Album", "Artist");
        inMailbox(() -> display.update(withScreen2("Home", "Settings", before)));
        frames.clear();
        inMailbox(() -> display.showBriefly(screen1("Hallo", "Welt"), brief().withScreen2(true)));
        assertEquals(List.of(640), offsets());
        assertArrayEquals(display.renderer().render(screen1("Hallo", "Welt"), "graphic-320x32", "standard", 320).bits(),
                bits(last("grfe")));

        frames.clear();
        inMailbox(() -> display.endAnimation());
        inMailbox(() -> display.update(screen1("Home", "Settings")));
        assertEquals(List.of(640), offsets());                          // screen 1 unchanged, screen 2 back
        assertArrayEquals(display.renderer().render(before, "graphic-320x32", "standard", 320).bits(),
                bits(last("grfe")));
    }

    /**
     * Perl: showBriefly with only a jive hash (currentSongLines with suppressDisplay) — nothing is drawn, the message
     * before ends, screen 2 takes its periodic updates (LMS 8.3.0: "Stopped (1 of 15)" replaces "Now Playing")
     */
    @Test
    void aPopupAloneEndsTheMessageBeforeWithoutDrawing_andLetsScreen2Update() {
        inMailbox(() -> display.update(withScreen2("Settings", "Audio", screen1("Now Playing (1 of 15) ", "Meds"))));
        inMailbox(() -> display.showBriefly(screen1("Now Playing (1 of 15) ", "Meds"),
                brief().withScreen2(true).withDuration(Duration.ofSeconds(30))));
        frames.clear();

        inMailbox(() -> display.showBriefly(DisplayParts.ofPopup(new Popup.LineIn()), 1000));
        assertEquals(List.of(), offsets());                             // nothing drawn
        assertEquals(5, display.getAnimateState());                     // a message of its own, 1 s
        assertEquals(1, display.getUpdateMode());

        inMailbox(() -> display.updateScreen2(screen1("Stopped (1 of 15) ", "Meds"), true));
        assertEquals(List.of(640), offsets());
        assertEquals(5, display.getAnimateState());
    }

    /** Perl: a brief message on screen 1 holds back the updates of screen 2 except the periodic ones */
    @Test
    void aBriefMessageOnScreen1LetsOnlyThePeriodicScreen2Through() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Meds", "Placebo"))));
        inMailbox(() -> display.showBriefly(screen1("Volume", "50"), brief()));
        frames.clear();
        inMailbox(() -> display.updateScreen2(screen1("Meds", "Placebo 0:31"), true));
        assertEquals(List.of(640), offsets());
        assertEquals(5, display.getAnimateState());                     // the message stays

        inMailbox(() -> display.updateScreen2(screen1("Meds", "Placebo 0:32"), false));  // not periodic: ends the message
        assertEquals(0, display.getAnimateState());
    }

    /** Perl: scrollInit on screen 2 — grfs and grfg with the screen number 2 */
    @Test
    void aLineTooLongOnScreen2ScrollsAsScreen2() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Album", LONG))));
        assertEquals(2, ByteBuffer.wrap(last("grfs")).get());           // screen 2
        assertEquals(2, ByteBuffer.wrap(last("grfg")).getShort());
    }

    /** Perl: scrollHeader of the Transporter — the server steps screen 2 at offset 640 (the SoftSqueeze) */
    @Test
    void theServerScrollsScreen2AtItsOffset() {
        TransporterDisplay soft = new TransporterDisplay(DisplayContexts.of(
                DeviceProfiles.of(6, 1, DisplayContexts.ID, ""), frames::add));
        inMailbox(() -> soft.update(withScreen2("Home", "Settings", screen1("Album", LONG))));
        assertEquals(0, count("grfs"));
        assertEquals(640, offset(last("grfe")));
        assertFalse(soft.inhibitSaver());                               // Perl: only the first run of screen 1 counts
    }

    /** Perl: pushpopScreen2 — the new screen 2 slides with the pushed lines, one frame over both screens */
    @Test
    void thePendingScreen2GoesWithThePush() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Album", "Artist"))));
        frames.clear();
        Lines nowPlaying = screen1("Paused", "Meds");
        inMailbox(() -> display.screen2WithNextUpdate(nowPlaying));
        inMailbox(() -> display.update(screen1("Home", "Music").toBuilder().transition(Transition.PUSH_RIGHT).build()));
        inMailbox(() -> display.drawPendingScreen2());                                   // taken already: nothing more
        assertEquals(List.of(0), offsets());
        assertEquals(2 * SCREEN_BYTES, bits(last("grfe")).length);
        assertArrayEquals(display.renderer().render(nowPlaying, "graphic-320x32", "standard", 320).bits(),
                Arrays.copyOfRange(bits(last("grfe")), SCREEN_BYTES, 2 * SCREEN_BYTES));
    }

    /** No lines of screen 1 came: screen 2 alone */
    @Test
    void aPendingScreen2WithoutLinesIsDrawnAlone() {
        inMailbox(() -> display.update(withScreen2("Home", "Settings", screen1("Album", "Artist"))));
        frames.clear();
        inMailbox(() -> display.screen2WithNextUpdate(Lines.empty()));
        inMailbox(() -> display.drawPendingScreen2());
        assertEquals(List.of(640), offsets());
    }

    @Test
    void aSqueezebox2HasNoScreen2() {
        Squeezebox2Display sb2 = new Squeezebox2Display(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2, frames::add));
        inMailbox(() -> sb2.update(withScreen2("Home", "Settings", screen1("Meds", "Placebo"))));
        inMailbox(() -> sb2.updateScreen2(Lines.empty(), false));
        assertEquals(List.of(0), offsets());
    }

    /**
     * Perl: Transporter::showVisualizer — on while the player is on, also stopped; off for a digital input (the
     * engine is formally stopped then) and when the player is off
     */
    @Test
    void theVisualizerFollowsPowerAndTheDigitalInput() {
        PlayerSettings[] settings = { PlayerSettings.defaults(DeviceProfiles.of(5, 85, DisplayContexts.ID, "")) };
        DisplayContext context = DisplayContexts.of(DeviceProfiles.of(5, 85, DisplayContexts.ID, ""),
                frames::add, () -> settings[0]);
        Playback playback = mock(Playback.class);
        when(playback.isStopped()).thenReturn(true);
        inMailbox(() -> context.player().playback(playback));
        TransporterDisplay transporter = new TransporterDisplay(context);

        inMailbox(() -> transporter.update(screen1("Now Playing", "stopped")));
        assertNotEquals(0, last("visu")[0], "on and stopped: the meters at rest");

        when(playback.playsInput()).thenReturn(true);       // source:toslink
        inMailbox(() -> transporter.update(screen1("Now Playing", "Toslink")));
        assertEquals(0, last("visu")[0], "a digital input: none");

        when(playback.playsInput()).thenReturn(false);
        inMailbox(() -> transporter.update(screen1("Now Playing", "again")));
        assertNotEquals(0, last("visu")[0]);
        settings[0] = settings[0].withPower(settings[0].power().withOn(false));
        inMailbox(() -> transporter.update(screen1("", "off")));
        assertEquals(0, last("visu")[0], "off: none");
    }

    private static Brief brief() {
        return Brief.of(Duration.ofSeconds(1));
    }

    private List<Integer> offsets() {
        return all("grfe").stream().map(TransporterDisplayTest::offset).toList();
    }

    private long count640() {
        return all("grfe").stream().filter(f -> offset(f) == 640).count();
    }

    private static int offset(byte[] grfe) {
        return ((grfe[0] & 0xff) << 8) | (grfe[1] & 0xff);
    }

    private static byte[] bits(byte[] grfe) {
        return Arrays.copyOfRange(grfe, 4, grfe.length);
    }

    private List<byte[]> all(String op) {
        return frames.stream().filter(f -> f.op().equals(op)).map(DeviceFrame::payload).toList();
    }

    private long count(String op) {
        return all(op).size();
    }

    private byte[] last(String op) {
        List<byte[]> all = all(op);
        return all.get(all.size() - 1);
    }

    private byte[] last(String op, int offset) {
        return all(op).stream().filter(f -> offset(f) == offset).reduce((a, b) -> b).orElseThrow();
    }
}
