package net.haraldkreuzer.jslimserver.core.player;

import net.haraldkreuzer.jslimserver.core.device.DeviceProfile;
import net.haraldkreuzer.jslimserver.core.queue.Playable;
import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Preset;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The rule of saving a preset, for the buttons and for SqueezePlay alike (Perl: Client::setPreset). */
class PlayerSettingsPresetTest {

    @Test
    void aPresetNeedsASlotAUrlAndAText_asPerlSeesThem() {
        assertThat(Preset.of(3, new Playable("http://radio/1", "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty())))
                .contains(new Preset(3, "http://radio/1", "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty()));
        // Perl: return unless $args->{slot} && $args->{URL} && $args->{text} — "0" is false (measured: LMS 8.3.0)
        assertThat(Preset.of(3, new Playable("http://radio/1", "0", UrlKind.AUDIO, Optional.empty(), Optional.empty()))).isEmpty();
        assertThat(Preset.of(3, new Playable("", "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty()))).isEmpty();
        assertThat(Preset.of(3, new Playable(null, "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty()))).isEmpty();
        assertThat(Preset.of(0, new Playable("http://radio/1", "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty()))).isEmpty();
        assertThat(Preset.of(11, new Playable("http://radio/1", "SWR3", UrlKind.AUDIO, Optional.empty(), Optional.empty()))).isEmpty();
    }

    @Test
    void theParserOnlyIfGiven() {
        assertThat(Preset.of(1, new Playable("u", "t", UrlKind.AUDIO, Optional.of(""), Optional.empty()))).contains(new Preset(1, "u", "t", UrlKind.AUDIO, Optional.empty(), Optional.empty()));
        assertThat(Preset.of(1, new Playable("u", "t", UrlKind.PLAYLIST, Optional.of("Slim::Plugin::Foo"), Optional.empty())))
                .contains(new Preset(1, "u", "t", UrlKind.PLAYLIST, Optional.of("Slim::Plugin::Foo"), Optional.empty()));
    }

    @Test
    void aPresetReplacesTheOneInItsSlot_inSlotOrder() {
        Preset one = new Preset(1, "u1", "One", UrlKind.AUDIO, Optional.empty(), Optional.empty());
        Preset five = new Preset(5, "u5", "Five", UrlKind.AUDIO, Optional.empty(), Optional.empty());
        Preset newFive = new Preset(5, "u5b", "New Five", UrlKind.AUDIO, Optional.empty(), Optional.empty());
        Preset three = new Preset(3, "u3", "Three", UrlKind.AUDIO, Optional.empty(), Optional.empty());
        PlayerSettings settings = PlayerSettings.defaults(DeviceProfile.CLIENT).withPresets(List.of(five, one));

        assertThat(settings.withPreset(newFive).withPreset(three).presets()).containsExactly(one, three, newFive);
    }

    /** A client that knows no picture sets all presets: what keeps its slot and URL keeps its picture */
    @Test
    void allPresetsAtOnce_aPresetWithTheSameSlotAndUrlKeepsItsPicture() {
        Optional<String> logo = Optional.of("http://swr3/logo.png");
        Preset swr3 = new Preset(1, "http://swr3", "SWR3", UrlKind.AUDIO, Optional.empty(), logo);
        Preset fm4 = new Preset(2, "http://fm4", "FM4", UrlKind.AUDIO, Optional.empty(), logo);
        PlayerSettings settings = PlayerSettings.defaults(DeviceProfile.CLIENT).withPresets(List.of(swr3, fm4));

        List<Preset> set = settings.withPresetsKeepingImages(List.of(
                new Preset(1, "http://swr3", "SWR 3", UrlKind.AUDIO, Optional.empty(), Optional.empty()),
                new Preset(2, "http://oe1", "Ö1", UrlKind.AUDIO, Optional.empty(), Optional.empty()))).presets();

        assertThat(set).extracting(Preset::image).containsExactly(logo, Optional.empty());
        assertThat(set.getFirst().title()).isEqualTo("SWR 3");
    }
}
