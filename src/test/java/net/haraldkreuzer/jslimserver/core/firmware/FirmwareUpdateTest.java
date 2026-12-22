package net.haraldkreuzer.jslimserver.core.firmware;

import net.haraldkreuzer.jslimserver.TestDevice;
import net.haraldkreuzer.jslimserver.TestFirmware;
import net.haraldkreuzer.jslimserver.TestTexts;
import net.haraldkreuzer.jslimserver.core.player.Player;
import net.haraldkreuzer.jslimserver.screen.runtime.ScreenStack;
import net.haraldkreuzer.jslimserver.core.player.PlayerCommand;
import net.haraldkreuzer.jslimserver.core.player.PlayerControl;
import net.haraldkreuzer.jslimserver.core.device.PlayerId;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailbox;
import net.haraldkreuzer.jslimserver.core.device.PlayerMailboxes;
import net.haraldkreuzer.jslimserver.core.player.Players;
import net.haraldkreuzer.jslimserver.screen.BlockScreen;
import net.haraldkreuzer.jslimserver.screen.runtime.Screen;
import net.haraldkreuzer.jslimserver.screen.ScreenSavers;
import net.haraldkreuzer.jslimserver.core.player.DeviceFrame;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceFrames;
import net.haraldkreuzer.jslimserver.core.slimproto.DeviceProfiles;
import net.haraldkreuzer.jslimserver.core.slimproto.StreamDevice;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Brief;
import net.haraldkreuzer.jslimserver.core.slimproto.TestStreamDevices;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Display;
import net.haraldkreuzer.jslimserver.core.slimproto.display.TestDisplays;
import net.haraldkreuzer.jslimserver.core.slimproto.display.Lines;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The firmware update of a SlimProto player (Perl: Slimproto _hello_handler, _update_request_handler,
 * Squeezebox2::upgradeFirmware, Squeezebox::upgradeFirmware_SDK5), as compared against the LMS
 */
class FirmwareUpdateTest {

    @TempDir
    Path folder;
    private final List<DeviceFrame> frames = new CopyOnWriteArrayList<>();
    private final Display display = mock(Display.class);
    private final PlayerControl control = mock(PlayerControl.class);
    private final StreamDevice stream = mock(StreamDevice.class);
    private final PlayerMailboxes mailboxes = mock(PlayerMailboxes.class);
    private FirmwareUpdate update;

    @BeforeEach
    void setUp() throws IOException {
        for (String model : List.of("boom", "transporter")) {
            try (InputStream in = getClass().getResourceAsStream("/firmware/" + model + ".version")) {
                Files.copy(in, folder.resolve(model + ".version"));
            }
        }
        PlayerMailbox mailbox = mock(PlayerMailbox.class);
        doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(mailbox).post(any());
        when(mailboxes.of(any(PlayerId.class))).thenReturn(mailbox);
        when(display.vfdmodel()).thenReturn("graphic-160x32");
        when(display.symbols(any())).thenAnswer(call -> call.getArgument(0));
        when(display.progressBar(anyInt(), anyDouble(), anyBoolean())).thenAnswer(call -> "bar" + call.getArgument(1));
        update = new FirmwareUpdate(new Firmware(TestFirmware.in(folder)), new BlockScreen(mock(ScreenSavers.class)),
                control, mailboxes, TestTexts.TRANSLATIONS);
    }

    private Player player(int deviceId, int revision) {
        PlayerId id = PlayerId.of("00:04:20:ff:00:3" + deviceId % 10);
        Player player = new Players().connect(id, TestDevice.to(frames::add),
                DeviceProfiles.of(deviceId, revision, id, ""), String.valueOf(revision));
        TestDisplays.attach(player, display);
        TestStreamDevices.attach(player, stream);
        ScreenStack.of(player).push(Screen.NONE);
        return player;
    }

    private void image(String name, int size) throws IOException {
        Files.write(folder.resolve(name), new byte[size]);
    }

    private List<String> ops() {
        return frames.stream().map(DeviceFrame::op).toList();
    }

    private static String text(String token) {
        return TestTexts.TRANSLATIONS.text(token);
    }

    @Test
    void aPlayerThatNeedsAnUpgradeIsStopped_askedForIt_andBlocked() throws IOException {
        image("transporter_87.bin", 10);
        Player transporter = player(5, 80);
        assertThat(update.connected(transporter)).isTrue();
        // Perl: needsUpgrade — the status (player_needs_upgrade) reads it from the player
        assertThat(transporter.needsUpgrade()).isTrue();
        verify(control).execute(transporter.id(),new PlayerCommand.Stop());
        assertThat(ops()).contains("ureq");
        assertThat(ScreenStack.of(transporter).mode()).isEqualTo(BlockScreen.NAME);
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        assertThat(lines.getValue().line0).isEqualTo(text("PLAYER_NEEDS_UPGRADE_1"));
        assertThat(lines.getValue().line1).isEqualTo(text("PLAYER_NEEDS_UPGRADE_2"));
    }

    @Test
    void theBoomHasOneLine() throws IOException {
        image("boom_57.bin", 10);
        update.connected(player(10, 40));
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).update(lines.capture());
        assertThat(lines.getValue().line1).isEmpty();
    }

    @Test
    void upToDate_nothing_andALeftBlockGoes() {
        Player boom = player(10, 57);
        new BlockScreen(mock(ScreenSavers.class)).block(boom, Lines.builder().line0("x").build(), "upgrade", false);
        assertThat(update.connected(boom)).isFalse();
        assertThat(boom.needsUpgrade()).isFalse();
        assertThat(ops()).doesNotContain("ureq");
        assertThat(ScreenStack.of(boom).mode()).isEqualTo(Screen.NONE.name());
    }

    @Test
    void withoutTheImage_firmwareMissing() {
        Player boom = player(10, 40);
        assertThat(update.connected(boom)).isFalse();
        // Perl: needsUpgrade answers 0 without the file
        assertThat(boom.needsUpgrade()).isFalse();
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(lines.capture(), brief.capture());
        assertThat(lines.getValue().line0).isEqualTo(text("FIRMWARE_MISSING"));
        assertThat(lines.getValue().line1).isEqualTo(text("FIRMWARE_MISSING_DESC"));
        assertThat(brief.getValue().blockUpdate()).isTrue();
        assertThat(ops()).doesNotContain("ureq");
    }

    @Test
    void theRequest_theImageInPartsOf1024_thenUpdn() throws Exception {
        image("boom_57.bin", 2500);
        Player boom = player(10, 40);
        update.requested(boom);
        assertThat(boom.upgrading()).isTrue();
        verify(stream).stop();
        for (int i = 0; i < 100 && !ops().contains("updn"); i++) Thread.sleep(20);
        assertThat(ops()).containsSubsequence("upda", "upda", "upda", "updn");
        assertThat(frames.stream().filter(f -> f.op().equals("upda")).mapToInt(f -> f.payload().length).toArray())
                .containsExactly(1024, 1024, 452);
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).showBriefly(lines.capture(), any(Brief.class));
        assertThat(lines.getValue().line0).isEqualTo(text("UPDATING_FIRMWARE_BOOM"));
        assertThat(lines.getValue().line1).isEqualTo("bar1.0");
        assertThat(ScreenStack.of(boom).mode()).isEqualTo(Screen.NONE.name());
    }

    @Test
    void aReadErrorEndsTheSending_unblockAndUpdnFollow() throws Exception {
        // Perl upgradeFirmware_SDK5: a read error ends the loop, unblock and updn follow
        image("boom_57.bin", 2500);
        Resource broken = mock(Resource.class);
        when(broken.contentLength()).thenReturn(2500L);
        when(broken.getFilename()).thenReturn("boom_57.bin");
        when(broken.getInputStream()).thenReturn(new InputStream() {
            private int left = 1024;

            @Override
            public int read() throws IOException {
                if (left-- > 0) return 0;
                throw new IOException("broken image");
            }
        });
        Firmware firmware = spy(new Firmware(TestFirmware.in(folder)));
        doReturn(Optional.of(broken)).when(firmware).file("boom", 57);
        update = new FirmwareUpdate(firmware, new BlockScreen(mock(ScreenSavers.class)), control, mailboxes,
                TestTexts.TRANSLATIONS);
        Player boom = player(10, 40);

        update.requested(boom);
        for (int i = 0; i < 100 && !ops().contains("updn"); i++) Thread.sleep(20);

        assertThat(ops()).containsSubsequence("upda", "updn");
        assertThat(ScreenStack.of(boom).mode()).isEqualTo(Screen.NONE.name());
    }

    @Test
    void theBoomsTwoSteps() throws Exception {
        image("boom_30.bin", 10);
        image("boom_57.bin", 10);
        Player boom = player(10, 12);
        update.requested(boom);
        for (int i = 0; i < 100 && !ops().contains("updn"); i++) Thread.sleep(20);
        ArgumentCaptor<Lines> lines = ArgumentCaptor.forClass(Lines.class);
        verify(display, atLeastOnce()).showBriefly(lines.capture(), any(Brief.class));
        assertThat(lines.getValue().line0).isEqualTo(text("UPDATING_FIRMWARE_BOOM") + " (1 " + text("OUT_OF") + " 2)");
    }

    @Test
    void theRequestWithoutTheImage_updnAfterTheMessage() {
        Player boom = player(10, 57);
        update.requested(boom);
        ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
        verify(display).showBriefly(any(Lines.class), brief.capture());
        assertThat(ops()).doesNotContain("updn");
        brief.getValue().done().run();
        assertThat(ops()).contains("updn");
        assertThat(boom.upgrading()).isFalse();
        verify(stream, never()).stop();
    }

    @Test
    void theUpdnFrame() {
        assertThat(DeviceFrames.updateDone().payload()).containsExactly(' ');
        assertThat(DeviceFrames.updateRequest().payload()).isEmpty();
    }
}
