package net.haraldkreuzer.jslimserver.core.slimproto.display;

import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import org.junit.jupiter.api.AfterEach;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.display.font.Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Squeezebox2Display — the lines rendered with the LMS fonts and sent as grfe frames (Perl: Squeezebox2 updateScreen,
 * drawFrameBuf, pushBumpAnimate). The frames go to a list instead of a socket.
 */
class Squeezebox2DisplayTest {

    private final List<DeviceFrame> frames = new ArrayList<>();
    private Squeezebox2Display display;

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
        display = new Squeezebox2Display(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2, frames::add));
    }

    @Test
    void dimensions_areCorrect() {
        assertEquals(320, display.getWidth());
        assertEquals(32, display.getHeight());
    }

    @Test
    void vfdmodel_returnsCorrectString() {
        assertEquals("graphic-320x32", display.vfdmodel());
    }

    @Test
    void render_sendsTheFrameOfTheRendererAsGrfe() {
        Lines lines = new Lines("Home", "3 of 10", "Music Library", null, Transition.CUT);
        inMailbox(() -> display.render(lines));

        byte[] grfe = lastGrfe();
        assertEquals(0, grfe[0]);                    // offset: screen 1
        assertEquals(0, grfe[1]);
        assertEquals('c', grfe[2]);                  // transition: cut
        assertEquals(0, grfe[3]);                    // parameter
        byte[] expected = display.renderer().render(lines, "graphic-320x32", "standard", 320).bits();
        assertArrayEquals(expected, Arrays.copyOfRange(grfe, 4, grfe.length));
        assertEquals(4 + 320 * 4, grfe.length);
    }

    @Test
    void pushUp_movesTheRowsOfLine1_theExtentOfItsFont() {
        inMailbox(() -> display.render(new Lines("Music Library", null, "Artists", null, Transition.PUSH_UP)));
        byte[] grfe = lastGrfe();
        assertEquals('u', grfe[2]);
        assertEquals(display.renderer().render(new Lines("", null, "", null, Transition.CUT), "graphic-320x32", "standard", 320).extent(),
                grfe[3]);
    }

    /**
     * Perl: pushBumpAnimate holds back the periodic updates (updateMode 1) until the ANIC, which sets an update a
     * second later; the next update kills that timer and any animation
     */
    @Test
    void aPushHoldsBackThePeriodicUpdatesUntilTheAnic() {
        inMailbox(() -> display.update(new Lines("Music Library", "1 of 9", "Artists", null, Transition.PUSH_DOWN)));
        assertEquals('d', lastGrfe()[2]);
        assertEquals(1, display.getAnimateState());
        assertEquals(1, display.getUpdateMode());

        inMailbox(() -> display.clientAnimationComplete(ByteBuffer.wrap(new byte[]{1})));
        assertEquals(2, display.getAnimateState());       // the update after the ANIC is pending
        assertEquals(0, display.getUpdateMode());
        assertNotNull(display.getAnimationTimer());

        int sent = grfeCount();
        inMailbox(() -> display.update(new Lines("Music Library", null, "Artists", null, Transition.CUT)));
        assertEquals(sent + 1, grfeCount());
        assertEquals('c', lastGrfe()[2]);
        assertEquals(0, display.getAnimateState());
        assertNull(display.getAnimationTimer());          // killed
    }

    private static final String LONG = "The quick brown fox jumps over the lazy dog and keeps on running far beyond";

    /** Perl: updateScreen sends a screen only if it changed */
    @Test
    void theSameScreenIsNotSentAgain_untilTheReconnect() {
        Lines lines = new Lines("Home", null, "Music Library", null, Transition.CUT);
        inMailbox(() -> display.update(lines));
        int sent = grfeCount();
        inMailbox(() -> display.update(lines));
        assertEquals(sent, grfeCount());

        inMailbox(() -> display.resetDisplay());                            // Perl: Squeezebox::reconnect
        inMailbox(() -> display.update(lines));
        assertEquals(sent + 1, grfeCount());
    }

    /** Perl: scrollInit on a player that scrolls itself — grfs with the columns, then grfg with the screen */
    @Test
    void aLineTooLongScrollsOnThePlayer() {
        Lines lines = new Lines("Now Playing", "2:31", LONG, null, Transition.CUT);
        inMailbox(() -> display.update(lines));
        Frame frame = display.renderer().render(lines, "graphic-320x32", "standard", 320, Renderer.Scrolling.WRAPPED, 2);

        ByteBuffer grfs = ByteBuffer.wrap(last("grfs"));
        assertEquals(1, grfs.get());                                   // screen 1
        assertEquals(1, grfs.get());                                   // to the left
        assertEquals(3600, grfs.getInt());                             // scrollPause 3.6 s
        assertEquals(33, grfs.getInt());                               // scrollRate 0.033 s
        assertEquals(2, grfs.getShort());                              // scrollPixels
        assertEquals(0, grfs.getShort());                              // not once
        assertEquals(frame.scroll().end() / 4, grfs.getShort());       // the width in columns
        int parts = (int) frames.stream().filter(f -> f.op().equals("grfs")).count();
        assertEquals((frame.scroll().bits().length + 1279) / 1280, parts);

        byte[] grfg = last("grfg");
        assertEquals(1, grfg[1]);                                      // screen 1
        assertEquals(1280 / 4, ((grfg[2] & 0xff) << 8) | (grfg[3] & 0xff));
        assertArrayEquals(frame.bits(), Arrays.copyOfRange(grfg, 4, grfg.length));
    }

    /** Perl: scrollUpdateBackground — the same line keeps scrolling, a new screen behind it */
    @Test
    void anotherOverlayIsANewBackground_theLineKeepsScrolling() {
        inMailbox(() -> display.update(new Lines("Now Playing", "2:31", LONG, null, Transition.CUT)));
        long grfs = count("grfs");
        long grfg = count("grfg");
        inMailbox(() -> display.update(new Lines("Now Playing", "2:32", LONG, null, Transition.CUT)));
        assertEquals(grfs, count("grfs"));
        assertEquals(grfg + 1, count("grfg"));

        inMailbox(() -> display.update(new Lines("Now Playing", "2:32", LONG, null, Transition.CUT)));
        assertEquals(grfg + 1, count("grfg"));                       // nothing changed

        int sent = grfeCount();
        inMailbox(() -> display.update(new Lines("Now Playing", "2:33", "Short", null, Transition.CUT)));
        assertEquals(sent + 1, grfeCount());                            // scrolling ends with a screen
    }

    /** Perl: a player without scrolling of its own (the SoftSqueeze) — the server steps the line */
    @Test
    void withoutScrollingOfItsOwnTheServerScrolls() {
        Squeezebox2Display soft = new Squeezebox2Display(DisplayContexts.of(
                DeviceProfiles.of(11, 1, DisplayContexts.ID, ""), frames::add));
        inMailbox(() -> soft.update(new Lines("Now Playing", null, LONG, null, Transition.CUT)));
        assertEquals(0, count("grfs"));
        assertEquals(1, grfeCount());                                   // the first screen, then the pause
        assertTrue(soft.inhibitSaver());                                // Perl: no screensaver on the first run
        inMailbox(() -> soft.update(new Lines("Now Playing", null, "Short", null, Transition.CUT)));
        assertFalse(soft.inhibitSaver());
    }

    /** A disconnected player gets no frames: the line the server scrolls stops, a new screen is not drawn */
    @Test
    void aDisconnectedPlayerGetsNoFrames_andNoLineScrolls() {
        TestDevice device = TestDevice.to(frames::add);
        Squeezebox2Display soft = new Squeezebox2Display(DisplayContexts.of(
                DeviceProfiles.of(11, 1, DisplayContexts.ID, ""), device));
        inMailbox(() -> soft.update(new Lines("Now Playing", null, LONG, null, Transition.CUT)));
        assertTrue(soft.scrolling());

        device.close();
        inMailbox(() -> soft.killAnimation());
        assertFalse(soft.scrolling());
        int sent = grfeCount();
        inMailbox(() -> soft.update(new Lines("Now Playing", null, LONG + " again", null, Transition.CUT)));
        assertFalse(soft.scrolling());
        assertEquals(sent, grfeCount());

        device.open();
        inMailbox(() -> soft.resetDisplay());                                            // Perl: Squeezebox::reconnect
        inMailbox(() -> soft.update(new Lines("Now Playing", null, LONG + " again", null, Transition.CUT)));
        assertTrue(soft.scrolling());
        assertEquals(sent + 1, grfeCount());
    }

    /** Perl: render($parts) of a showBriefly — centered lines are centered, overlays and fonts count */
    @Test
    void aBriefMessageKeepsItsCenterOverlayAndFonts() {
        DisplayParts parts = new DisplayParts();
        parts.center = List.of("Wednesday", "12:41");
        parts.overlay = Arrays.asList("\u0010", null);
        parts.fonts = Map.of("graphic-320x32", ScreenFonts.Parts.overlay("standard.1"));
        inMailbox(() -> display.showBriefly(parts, 1000));
        Lines expected = Lines.builder().center0("Wednesday").center1("12:41").overlay0("\u0010")
                .fonts(parts.fonts).build();
        assertArrayEquals(display.renderer().render(expected, "graphic-320x32", "standard", 320).bits(),
                Arrays.copyOfRange(lastGrfe(), 4, lastGrfe().length));
    }

    /** Perl: showBriefly with blockUpdate — no update while it shows */
    @Test
    void aBlockingBriefMessageHoldsBackAllUpdates() {
        inMailbox(() -> display.showBriefly(new Lines("Welcome", null, "Free your music", null, Transition.CUT),
                Brief.of(Duration.ofSeconds(1)).withBlockUpdate(true)));
        assertEquals(2, display.getUpdateMode());
        int sent = grfeCount();
        inMailbox(() -> display.update(new Lines("Home", null, "Music Library", null, Transition.CUT)));
        assertEquals(sent, grfeCount());
    }

    /**
     * Perl: showBriefly with scroll — a line too long runs once (grfs with the once flag) and the message has no
     * duration; the player's ANIC ANIM_SCROLL_ONCE ends it a pause later, then its callback runs
     */
    @Test
    void aMessageRunningToItsEndEndsAfterTheRun() {
        List<String> done = new ArrayList<>();
        inMailbox(() -> display.showBriefly(new Lines("Message", null, LONG, null, Transition.CUT),
                Brief.of(Duration.ofSeconds(3)).withScrollToEnd(true).withBlockUpdate(true)
                        .withDone(() -> done.add("done"))));
        ByteBuffer grfs = ByteBuffer.wrap(last("grfs"));
        grfs.position(12);                                              // pack 'ccNNnnn': after screen … pixels
        assertEquals(1, grfs.getShort());                              // runs once
        assertNull(display.getAnimationTimer());                       // no duration
        assertEquals(2, display.getUpdateMode());

        inMailbox(() -> display.clientAnimationComplete(ByteBuffer.wrap(new byte[]{0x02 | 0x04})));
        assertNotNull(display.getAnimationTimer());                     // the pause after the run
        assertTrue(done.isEmpty());
        inMailbox(() -> display.endAnimation());
        assertEquals(List.of("done"), done);
        assertEquals(0, display.getUpdateMode());
    }

    /** Perl: a line that fits — the message ends after its duration */
    @Test
    void aMessageThatFitsEndsAfterItsDuration() {
        inMailbox(() -> display.showBriefly(new Lines("Message", null, "Short", null, Transition.CUT),
                Brief.of(Duration.ofSeconds(3)).withScrollToEnd(true)));
        assertEquals(0, count("grfs"));
        assertNotNull(display.getAnimationTimer());
    }

    /** Perl: update in showBriefly kills the message before — its callback runs */
    @Test
    void aNewMessageEndsTheOneBefore() {
        List<String> done = new ArrayList<>();
        inMailbox(() -> display.showBriefly(new Lines("First", null, "", null, Transition.CUT),
                Brief.of(Duration.ofSeconds(3)).withDone(() -> done.add("first"))));
        inMailbox(() -> display.showBriefly(new Lines("Second", null, "", null, Transition.CUT),
                Brief.of(Duration.ofSeconds(3))));
        assertEquals(List.of("first"), done);
    }

    /** Perl: return if update blocked — no message while a blocking one shows */
    @Test
    void noMessageWhileABlockingOneShows() {
        inMailbox(() -> display.showBriefly(new Lines("Welcome", null, "", null, Transition.CUT),
                Brief.of(Duration.ofSeconds(1)).withBlockUpdate(true)));
        int sent = grfeCount();
        inMailbox(() -> display.showBriefly(new Lines("Other", null, "", null, Transition.CUT), Brief.of(Duration.ofSeconds(1))));
        assertEquals(sent, grfeCount());
    }

    /** Perl: brightness — the message shows at its level, the old one comes back at the end */
    @Test
    void aMessageShowsAtItsBrightness() {
        int level = display.brightness();
        int bright = level == 1 ? 2 : 1;
        inMailbox(() -> display.showBriefly(new Lines("Bright", null, "", null, Transition.CUT),
                Brief.of(Duration.ofSeconds(1)).withBrightness(bright)));
        assertEquals(bright, display.brightness());
        inMailbox(() -> display.endAnimation());
        assertEquals(level, display.brightness());
    }

    @Test
    void bump_animatesTheLastScreen() {
        inMailbox(() -> display.render(new Lines("Home", null, "Settings", null, Transition.CUT)));
        byte[] screen = Arrays.copyOfRange(lastGrfe(), 4, lastGrfe().length);
        inMailbox(() -> display.bumpRight());
        byte[] bump = lastGrfe();
        assertEquals('R', bump[2]);
        assertArrayEquals(screen, Arrays.copyOfRange(bump, 4, bump.length));
    }

    @Test
    void measureText_inTheFontOfTheLine_countedFromOne() {
        Fonts fonts = display.context.fonts();
        assertEquals(fonts.measureText("standard.1", "Home"), display.measureText("Home", 1));
        assertEquals(fonts.measureText("standard.2", "Home"), display.measureText("Home", 2));
        assertEquals(0, display.measureText(null, 2));
    }

    @Test
    void theBoomRendersItsFamily_160ColumnsWide() {
        BoomDisplay boom = new BoomDisplay(DisplayContexts.of(DeviceProfiles.of(10, 60, DisplayContexts.ID, ""),
                frames::add));
        Lines lines = new Lines("Home", null, "Music Library", null, Transition.CUT);
        inMailbox(() -> boom.render(lines));
        byte[] grfe = lastGrfe();
        assertEquals(4 + 160 * 4, grfe.length);
        assertArrayEquals(boom.renderer().render(lines, "graphic-160x32", boom.fonts(), 160).bits(),
                Arrays.copyOfRange(grfe, 4, grfe.length));
        assertTrue(boom.fonts().endsWith("_n"), boom.fonts());
    }

    private int grfeCount() {
        return (int) frames.stream().filter(f -> f.op().equals("grfe")).count();
    }

    private long count(String op) {
        return frames.stream().filter(f -> f.op().equals(op)).count();
    }

    private byte[] last(String op) {
        return frames.stream().filter(f -> f.op().equals(op)).reduce((a, b) -> b).orElseThrow().payload();
    }

    /** A display whose displaystatus notifications go to {@code events}, with a subscription (notifyLevel 1) */
    private Squeezebox2Display subscribed(List<DisplayNotified> events) {
        Squeezebox2Display subscribed = new Squeezebox2Display(DisplayContexts.of(DisplayContexts.SQUEEZEBOX2,
                frames::add, () -> PlayerSettings.defaults(DisplayContexts.SQUEEZEBOX2), events::add));
        inMailbox(() -> subscribed.setNotifyLevel(1));
        return subscribed;
    }

    /**
     * Perl: showBriefly without a jive key (show, display) — the subscribers get the lines; centered lines
     * if there are only those, none for a message on screen 2
     */
    @Test
    void aMessageWithoutPopupNotifiesItsLines() {
        List<DisplayNotified> events = new ArrayList<>();
        Squeezebox2Display subscribed = subscribed(events);

        inMailbox(() -> subscribed.showBriefly(Lines.builder().line0("Hello").line1("World").build(),
                Brief.of(Duration.ofSeconds(3))));
        inMailbox(() -> subscribed.endAnimation());
        inMailbox(() -> subscribed.showBriefly(Lines.builder().center0("Big").center1("Text").build(),
                Brief.of(Duration.ofSeconds(2))));

        assertEquals(2, events.size());
        DisplayParts lines = events.get(0).parts();
        assertEquals(List.of("Hello", "World"), lines.line);
        assertEquals(Popup.FROM_LINES, lines.popup);
        assertEquals(3000, events.get(0).durationMs());
        DisplayParts centered = events.get(1).parts();
        assertNull(centered.line);
        assertEquals(List.of("Big", "Text"), centered.center);
    }

    /** Perl: jive => undef (mixerDisplay, the welcome …) — the event says it, the subscribers drop it */
    @Test
    void aMessageWithoutPopupForTheControllersSaysSo() {
        List<DisplayNotified> events = new ArrayList<>();
        Squeezebox2Display subscribed = subscribed(events);

        inMailbox(() -> subscribed.showBriefly(Lines.builder().line0("Bass (0)").build(),
                Brief.of(Duration.ofSeconds(1)).withPopup(Popup.NONE)));

        assertEquals(Popup.NONE, events.getFirst().parts().popup);
    }

    private byte[] lastGrfe() {
        return frames.stream().filter(f -> f.op().equals("grfe")).reduce((a, b) -> b).orElseThrow().payload();
    }
}
