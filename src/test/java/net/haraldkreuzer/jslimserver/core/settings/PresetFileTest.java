package net.haraldkreuzer.jslimserver.core.settings;

import net.haraldkreuzer.jslimserver.core.library.UrlKind;
import net.haraldkreuzer.jslimserver.core.player.PlayerSettings.Preset;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The presets of player.yaml: older files keep the kind as the LMS names it (audio), and load without an image */
class PresetFileTest {

    private final YAMLMapper mapper = SettingsFiles.mapper();

    private Preset read(String kind) {
        // as a preset without image looks in YAML: withNewKeys adds the absent optional key
        JsonNode written = mapper.readTree("slot: 1\nurl: http://radio/1\ntitle: Radio\nkind: " + kind
                + "\nparser: null\n");
        return mapper.treeToValue(SettingsFiles.withNewKeys(written, Preset.class), Preset.class);
    }

    @Test
    void anOlderFileKeepsItsPresets() {
        assertThat(read("audio")).isEqualTo(new Preset(1, "http://radio/1", "Radio", UrlKind.AUDIO, Optional.empty(), Optional.empty()));
        assertThat(read("playlist").kind()).isEqualTo(UrlKind.PLAYLIST);
        // Perl: XMLBrowser types that are menus (opml, outline …)
        assertThat(read("opml").kind()).isEqualTo(UrlKind.LINK);
    }

    @Test
    void aPresetWithoutPictureReadsAsNone_withOneItKeepsIt() {
        assertThat(read("audio").image()).isEmpty();
        String yaml = mapper.writeValueAsString(new Preset(1, "http://radio/1", "Radio", UrlKind.AUDIO,
                Optional.empty(), Optional.of("http://radio/logo.png")));
        assertThat(mapper.readValue(yaml, Preset.class).image()).contains("http://radio/logo.png");
    }

    @Test
    void theFileWritesTitleKindAndImage() {
        String yaml = mapper.writeValueAsString(new Preset(1, "http://radio/1", "Radio", UrlKind.PLAYLIST,
                Optional.empty(), Optional.of("http://radio/logo.png")));

        assertThat(yaml).contains("title: Radio").contains("kind: PLAYLIST").contains("image: http://radio/logo.png");
        assertThat(mapper.readValue(yaml, Preset.class).kind()).isEqualTo(UrlKind.PLAYLIST);
    }
}
