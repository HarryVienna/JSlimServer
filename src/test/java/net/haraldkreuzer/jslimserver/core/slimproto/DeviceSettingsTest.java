package net.haraldkreuzer.jslimserver.core.slimproto;

import org.junit.jupiter.api.AfterEach;
import java.util.function.Function;
import net.haraldkreuzer.jslimserver.core.settings.SettingsValues;
import net.haraldkreuzer.jslimserver.core.settings.SettingsChanged;
import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.core.event.PlayerEvent;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.player.VolumeSequence;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Playback;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettingsService;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.core.settings.ServerSettings;
import net.haraldkreuzer.jslimserver.core.settings.SettingsStore;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which change of the player settings sends which frame to which device. */
class DeviceSettingsTest {

    private static final PlayerId BOOM_ID = PlayerId.of("00:04:20:12:34:56");
    private static final PlayerId SB3_ID = PlayerId.of("00:04:20:05:00:01");
    private static final PlayerId TRANSPORTER_ID = PlayerId.of("00:04:20:10:00:01");
    private static final DeviceProfile BOOM = DeviceProfiles.of(10, 60, BOOM_ID, "");
    private static final DeviceProfile SB3 = DeviceProfiles.of(4, 137, SB3_ID, "");
    private static final DeviceProfile TRANSPORTER = DeviceProfiles.of(5, 87, TRANSPORTER_ID, "");

    private final Players players = new Players();
    private final PlayerSettingsService settings = mock(PlayerSettingsService.class);
    private final SettingsStore store = mock(SettingsStore.class);
    private final PlayerMailboxes mailboxes = new PlayerMailboxes();
    private final DeviceSettings deviceSettings = new DeviceSettings(players, settings, store, mailboxes);
    private final List<DeviceFrame> boomFrames = new ArrayList<>();
    private final List<DeviceFrame> sb3Frames = new ArrayList<>();
    private final List<DeviceFrame> transporterFrames = new ArrayList<>();
    /** for each frame to the Boom: whether it was sent in the Boom's mailbox */
    private final List<Boolean> boomFramesInMailbox = new ArrayList<>();

    @SuppressWarnings("unchecked")
    DeviceSettingsTest() {
        players.connect(BOOM_ID, TestDevice.to(frame -> {
            boomFrames.add(frame);
            boomFramesInMailbox.add(mailboxes.of(BOOM_ID).isCurrent());
        }), BOOM, "60");
        players.connect(SB3_ID, TestDevice.to(sb3Frames::add), SB3, "137");
        players.connect(TRANSPORTER_ID, TestDevice.to(transporterFrames::add), TRANSPORTER, "87");
        playing(SB3_ID, false);
        when(store.get(ServerSettings.AREA)).thenReturn(ServerSettings.DEFAULTS);
        // the service: the change on the defaults of the SB3, refused or taken (not stored, the tests read get)
        when(settings.tryUpdate(eq(PlayerSettings.AREA), eq(SB3_ID), any())).thenAnswer(i ->
                ((Function<PlayerSettings, SettingsValues.Outcome<PlayerSettings>>) i.getArgument(2))
                        .apply(PlayerSettings.defaults(SB3)));
    }

    @AfterEach
    void stopMailboxes() {
        mailboxes.shutdown();
    }

    /** a playback that plays or not, attached in the player's mailbox */
    private void playing(PlayerId player, boolean playing) {
        Playback playback = mock(Playback.class);
        when(playback.isStopped()).thenReturn(!playing);
        mailboxes.of(player).run(() -> players.of(player).orElseThrow().playback(playback));
    }

    /**
     * a step of the player in its mailbox, as when it runs: a frame of the device, an event of its playback, a change
     * of its settings
     */
    private void inMailbox(PlayerId player, Runnable step) {
        mailboxes.of(player).run(step);
    }

    private void change(PlayerId player, DeviceProfile device, UnaryOperator<PlayerSettings> change) {
        PlayerSettings before = PlayerSettings.defaults(device);
        inMailbox(player, () -> deviceSettings.onSettings(new SettingsChanged.PerPlayer<>(player, PlayerSettings.AREA,
                before, change.apply(before))));
    }

    /** A change of the server settings, and the tasks it gave the players' mailboxes done */
    private void serverSettings(ServerSettings after) {
        deviceSettings.onServerSettings(new SettingsChanged.Global<>(ServerSettings.AREA, ServerSettings.DEFAULTS,
                after));
        for (PlayerId id : List.of(BOOM_ID, SB3_ID, TRANSPORTER_ID)) mailboxes.of(id).run(() -> { });
    }

    private void audio(PlayerId player, DeviceProfile device, UnaryOperator<PlayerSettings.Audio> change) {
        change(player, device, s -> s.withAudio(change.apply(s.audio())));
    }

    private static List<String> ops(List<DeviceFrame> frames) {
        return frames.stream().map(DeviceFrame::op).toList();
    }

    /** The frames as op and hex; the time of the Boom's clock is the current one, its encoding is DeviceFramesTest's */
    private static List<String> hex(List<DeviceFrame> frames) {
        return frames.stream().map(f -> f.op().equals("rtcs") && f.payload()[0] == 0x03 ? "rtcs 03 <now>"
                : f.op() + " " + HexFormat.of().formatHex(f.payload())).toList();
    }

    // =================================================================================================================
    // M1: the mixer
    // =================================================================================================================

    @Test
    void theBoomGetsItsToneAndStereoXl() {
        audio(BOOM_ID, BOOM, a -> a.withBass(5));
        assertThat(boomFrames).hasSize(1);
        assertThat(boomFrames.getFirst().payload()).isEqualTo(DeviceFrames.boomTone(5, 0, BOOM.mixer()).payload());

        boomFrames.clear();
        audio(BOOM_ID, BOOM, a -> a.withStereoXl(2));
        assertThat(boomFrames).singleElement()
                .satisfies(f -> assertThat(f.payload()).isEqualTo(DeviceFrames.boomStereoXl(2).payload()));
    }

    @Test
    void anotherDeviceHasNoToneControl() {
        audio(SB3_ID, SB3, a -> a.withStereoXl(2).withPitch(80));
        assertThat(sb3Frames).isEmpty();
    }

    @Test
    void balanceAndTheDigitalVolumeControlSendTheGainAgain() {
        audio(SB3_ID, SB3, a -> a.withBalance(-10));
        audio(SB3_ID, SB3, a -> a.withDigitalVolumeControl(false));
        audio(SB3_ID, SB3, a -> a.withPreampAttenuation(6));
        assertThat(ops(sb3Frames)).containsExactly("audg", "audg", "audg");
    }

    @Test
    void theVolumeGoesWithTheSequenceNumbersOfThePlayer() {
        Player sb3 = players.of(SB3_ID).orElseThrow();
        sb3.sequenceNumber(5);
        sb3.controllerSequence("radio", 2);
        audio(SB3_ID, SB3, a -> a.withVolume(60));
        audio(SB3_ID, SB3, a -> a.withVolume(-60));

        PlayerSettings.Audio audio = PlayerSettings.defaults(SB3).audio();
        assertThat(sb3Frames).extracting(DeviceFrame::payload).containsExactly(
                DeviceFrames.audg(60, SB3.volumeCurve(), audio.withVolume(60),
                        new VolumeSequence(5, "radio", 2)).payload(),
                // the controller's sequence once; muted: gain 0
                DeviceFrames.audg(-60, SB3.volumeCurve(), audio.withVolume(-60),
                        new VolumeSequence(5, null, null)).payload());
    }

    @Test
    void powerSwitchesTheOutputsButNotOfAnSB1() {
        change(SB3_ID, SB3, s -> s.withPower(s.power().withOn(false)));
        assertThat(ops(sb3Frames)).contains("aude");

        PlayerId sb1Id = PlayerId.of("00:04:20:00:00:01");
        DeviceProfile sb1 = DeviceProfiles.of(2, 40, sb1Id, "");
        List<DeviceFrame> sb1Frames = new ArrayList<>();
        players.connect(sb1Id, TestDevice.to(sb1Frames::add), sb1, "40");
        change(sb1Id, sb1, s -> s.withPower(s.power().withOn(false)));
        assertThat(sb1Frames).isEmpty();
    }

    @Test
    void aDeviceNotConnectedGetsNothing() {
        PlayerId gone = PlayerId.of("00:04:20:99:99:99");
        audio(gone, BOOM, a -> a.withBass(5));
        inMailbox(gone, () -> deviceSettings.connected(gone));
        assertThat(boomFrames).isEmpty();
        assertThat(sb3Frames).isEmpty();
    }

    // =================================================================================================================
    // M2: the settings the player keeps itself, the hardware, the clock
    // =================================================================================================================

    @Test
    void atTheHeloTheBoomGetsWhatItDoesNotKeepAndIsAskedForWhatItKeeps() {
        when(settings.get(PlayerSettings.AREA, BOOM_ID)).thenReturn(PlayerSettings.defaults(BOOM));
        inMailbox(BOOM_ID, () -> deviceSettings.connected(BOOM_ID));
        // the two woofer tables, the tone, StereoXL, the gain of the line in (level 50; the LMS 8.3.0 in this order,
        // recorded with a simulated Boom); name and DAC asked for; the clock (the default format has %p: 12 hours; now)
        assertThat(hex(boomFrames)).containsExactly(
                hex(DeviceFrames.boomWooferTables()).get(0), hex(DeviceFrames.boomWooferTables()).get(1),
                "bdac 04053700001717", "bdac 04112900000000000000000000000000000000", "bdac 0800002600", "aude 0101",
                "setd 00", "setd 04", "rtcs 000a", "rtcs 03 <now>", "grfb 0b02");
    }

    @Test
    void atTheHeloTheTransporterTellsItsSettingsAndGetsItsHardware() {
        when(settings.get(PlayerSettings.AREA, TRANSPORTER_ID)).thenReturn(PlayerSettings.defaults(TRANSPORTER));
        inMailbox(TRANSPORTER_ID, () -> deviceSettings.connected(TRANSPORTER_ID));
        assertThat(hex(transporterFrames)).containsExactly("aude 0101", "setd 00", "setd 04", "setd 01", "setd 02",
                "setd 03", "audc 00", "audf 0000", "audr 00", "grfb 0004",
                // Perl: Transporter::reconnect — the network, no digital input plays
                "audp 00");
    }

    // =================================================================================================================
    // the brightness of the display
    // =================================================================================================================

    private static UnaryOperator<PlayerSettings> brightness(UnaryOperator<PlayerSettings.Display.Brightness> change) {
        return s -> s.withDisplay(s.display().withBrightness(change.apply(s.display().brightness())));
    }

    @Test
    void aChangedLevelOfTheStateGoesToTheDisplayAtOnce() {
        change(SB3_ID, SB3, brightness(b -> b.withPowerOn(2)));
        assertThat(hex(sb3Frames)).containsExactly("grfb 0001");
    }

    @Test
    void theLevelOfAnotherStateSendsNothing() {
        change(SB3_ID, SB3, brightness(b -> b.withPowerOff(3).withIdle(0)));
        assertThat(sb3Frames).isEmpty();
    }

    @Test
    void powerOffAndOnTakeTheirLevels() {
        change(SB3_ID, SB3, s -> s.withPower(s.power().withOn(false)));
        // the outputs off; the SB3's level 1 is the register value 0
        assertThat(hex(sb3Frames)).containsExactly("aude 0000", "grfb 0000");

        sb3Frames.clear();
        PlayerSettings off = PlayerSettings.defaults(SB3).withPower(PlayerSettings.defaults(SB3).power().withOn(false));
        inMailbox(SB3_ID, () -> deviceSettings.onSettings(new SettingsChanged.PerPlayer<>(SB3_ID,PlayerSettings.AREA, off,
                off.withPower(off.power().withOn(true)))));
        assertThat(hex(sb3Frames)).containsExactly("aude 0101", "grfb 0004");
    }

    @Test
    void idleDimsAndAKeyRestores() {
        when(settings.get(PlayerSettings.AREA, SB3_ID)).thenReturn(PlayerSettings.defaults(SB3));
        inMailbox(SB3_ID, () -> deviceSettings.onIdle(new PlayerEvent.IdleChanged(SB3_ID,true)));
        // the SB3's idle level 2 is the register value 1, its level on 4 is 4
        inMailbox(SB3_ID, () -> deviceSettings.onIdle(new PlayerEvent.IdleChanged(SB3_ID,false)));
        assertThat(hex(sb3Frames)).containsExactly("grfb 0001", "grfb 0004");
    }

    @Test
    void idleDoesNotDimAPlayerThatIsOff() {
        PlayerSettings off = PlayerSettings.defaults(SB3).withPower(PlayerSettings.defaults(SB3).power().withOn(false));
        when(settings.get(PlayerSettings.AREA, SB3_ID)).thenReturn(off);
        inMailbox(SB3_ID, () -> deviceSettings.onIdle(new PlayerEvent.IdleChanged(SB3_ID,true)));
        assertThat(sb3Frames).isEmpty();
    }

    @Test
    void whileIdleAChangedIdleLevelGoesToTheDisplay() {
        players.of(SB3_ID).orElseThrow().idle(true);
        change(SB3_ID, SB3, brightness(b -> b.withPowerOn(2)));
        change(SB3_ID, SB3, brightness(b -> b.withIdle(3)));
        assertThat(hex(sb3Frames)).containsExactly("grfb 0003");
    }

    @Test
    void theBoomsSensorSettingsSendItsSensorLevelAgain() {
        change(BOOM_ID, BOOM, brightness(b -> b.withAutoSensitivity(20)));
        assertThat(hex(boomFrames)).containsExactly("grfb 0102");

        boomFrames.clear();
        change(BOOM_ID, BOOM, brightness(b -> b.withPowerOn(3).withMinAuto(5)));
        assertThat(hex(boomFrames)).containsExactly("grfb 0003");
    }

    @Test
    void aChangedNameGoesToTheStoppedPlayer() {
        change(SB3_ID, SB3, s -> s.withName("Küche"));
        assertThat(hex(sb3Frames)).containsExactly("setd 004bc3bc63686500");
    }

    @Test
    void whilePlayingTheChangeWaitsForTheStop() {
        playing(SB3_ID, true);
        change(SB3_ID, SB3, s -> s.withHardware(s.hardware().withDisableDac(true)));
        assertThat(sb3Frames).isEmpty();

        PlayerSettings now = PlayerSettings.defaults(SB3);
        when(settings.get(PlayerSettings.AREA, SB3_ID)).thenReturn(now.withHardware(now.hardware().withDisableDac(true)));
        inMailbox(SB3_ID, () -> deviceSettings.onPlayback(new PlayerEvent.PlaybackStateChanged(SB3_ID,PlayerEvent.Playback.STOPPED)));
        assertThat(hex(sb3Frames)).containsExactly("setd 0401");
    }

    @Test
    void theNextSetdWaitsForTheAnswerOfThePlayer() {
        change(SB3_ID, SB3, s -> s.withName("Bad"));
        change(SB3_ID, SB3, s -> s.withName("Flur"));
        assertThat(sb3Frames).hasSize(1);

        inMailbox(SB3_ID, () -> deviceSettings.received(SB3_ID, new ClientFrame.Setd(0, "Bad\0".getBytes(StandardCharsets.UTF_8))));
        when(settings.get(PlayerSettings.AREA, SB3_ID)).thenReturn(PlayerSettings.defaults(SB3).withName("Flur"));
        inMailbox(SB3_ID, () -> deviceSettings.onPlayback(new PlayerEvent.PlaybackStateChanged(SB3_ID,PlayerEvent.Playback.STOPPED)));
        assertThat(sb3Frames).hasSize(2);
    }

    @Test
    void theValueOfThePlayerBecomesTheSettingWithoutAnEcho() {
        inMailbox(SB3_ID, () -> deviceSettings.received(SB3_ID, new ClientFrame.Setd(0, "Wohnzimmer\0".getBytes(StandardCharsets.UTF_8))));
        verify(settings).tryUpdate(eq(PlayerSettings.AREA), eq(SB3_ID), any());

        // the change it causes does not go back to the player
        change(SB3_ID, SB3, s -> s.withName("Wohnzimmer"));
        assertThat(sb3Frames).isEmpty();
    }

    @Test
    void aPlayerWithoutAValueGetsTheServers() {
        when(settings.get(PlayerSettings.AREA, SB3_ID)).thenReturn(PlayerSettings.defaults(SB3).withName("Küche"));
        inMailbox(SB3_ID, () -> deviceSettings.received(SB3_ID, new ClientFrame.Setd(0, new byte[0])));
        verify(settings, never()).tryUpdate(any(), any(), any());
        assertThat(hex(sb3Frames)).containsExactly("setd 004bc3bc63686500");
    }

    @Test
    void transporterHardwareOnChangeOnly() {
        change(TRANSPORTER_ID, TRANSPORTER,
                s -> s.withHardware(s.hardware().withClockSource(PlayerSettings.ClockSource.WORD_CLOCK)));
        change(TRANSPORTER_ID, TRANSPORTER, s -> s.withHardware(s.hardware().withRolloffSlow(true)));
        assertThat(hex(transporterFrames)).containsExactly("audc 01", "audr 01");

        sb3Frames.clear();
        change(SB3_ID, SB3, s -> s.withHardware(s.hardware().withClockSource(PlayerSettings.ClockSource.WORD_CLOCK)));
        assertThat(sb3Frames).isEmpty();
    }

    @Test
    void theAnalogOutputOfTheBoom() {
        change(BOOM_ID, BOOM, s -> s.withHardware(s.hardware().withAnalogOut(Optional.of(PlayerSettings.AnalogOut.SUB_OUT))));
        assertThat(hex(boomFrames)).containsExactly("audo 01");
    }

    @Test
    void aNewTimeFormatSetsTheBoomsClock() {
        when(settings.get(PlayerSettings.AREA, BOOM_ID)).thenReturn(PlayerSettings.defaults(BOOM));
        ServerSettings twentyFour = ServerSettings.DEFAULTS.withText(ServerSettings.DEFAULTS.text().withTime("%H:%M"));
        serverSettings(twentyFour);
        assertThat(hex(boomFrames)).containsExactly("rtcs 000e", "rtcs 03 <now>");
        assertThat(sb3Frames).isEmpty();
        assertThat(transporterFrames).isEmpty();
    }

    /** A server setting changes on the thread that made it; the clock goes to the Boom in its own mailbox */
    @Test
    void theClockOfANewTimeFormatGoesInThePlayersMailbox() {
        when(settings.get(PlayerSettings.AREA, BOOM_ID)).thenReturn(PlayerSettings.defaults(BOOM));
        serverSettings(ServerSettings.DEFAULTS.withText(ServerSettings.DEFAULTS.text().withTime("%H:%M")));
        assertThat(boomFramesInMailbox).containsExactly(true, true);
    }

    /** Perl: DateTime::Plugin setChange timeFormat → Boom::setRTCTime, with the player's format */
    @Test
    void theClockFormatOfThePlayerSetsTheBoomsClock() {
        change(BOOM_ID, BOOM, s -> s.withScreenSavers(s.screenSavers().withClock(
                s.screenSavers().clock().withTimeFormat(Optional.of("%H:%M")))));
        assertThat(hex(boomFrames)).containsExactly("rtcs 000e", "rtcs 03 <now>");

        boomFrames.clear();
        change(SB3_ID, SB3, s -> s.withScreenSavers(s.screenSavers().withClock(
                s.screenSavers().clock().withTimeFormat(Optional.of("%H:%M")))));
        assertThat(sb3Frames).isEmpty();
    }

    /** Perl: setRTCTime takes the player's format before the server's */
    @Test
    void aNewServerFormatKeepsThePlayersOwn() {
        PlayerSettings twelve = PlayerSettings.defaults(BOOM);
        twelve = twelve.withScreenSavers(twelve.screenSavers().withClock(
                twelve.screenSavers().clock().withTimeFormat(Optional.of("%I:%M %p"))));
        when(settings.get(PlayerSettings.AREA, BOOM_ID)).thenReturn(twelve);
        ServerSettings twentyFour = ServerSettings.DEFAULTS.withText(ServerSettings.DEFAULTS.text().withTime("%H:%M"));
        serverSettings(twentyFour);
        assertThat(hex(boomFrames)).containsExactly("rtcs 000a", "rtcs 03 <now>");
    }
}
