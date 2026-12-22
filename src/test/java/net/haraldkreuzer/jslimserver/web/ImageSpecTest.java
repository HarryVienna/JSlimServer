package net.haraldkreuzer.jslimserver.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The spec of an image's file name (Perl: Web::Graphics artworkRequest, parseSpec) */
class ImageSpecTest {

    @Test
    void sizeModeAndExtension() {
        assertThat(ImageSpec.parse("cover_41x41_m.png")).isEqualTo(new ImageSpec("41x41_m.png", 41, 41, 'm', "png"));
        assertThat(ImageSpec.parse("cover_300x300_o.jpg")).isEqualTo(new ImageSpec("300x300_o.jpg", 300, 300, 'o', "jpg"));
        assertThat(ImageSpec.parse("image_50x50_p.PNG").extension()).isEqualTo("png");
    }

    @Test
    void xIsTheSideFromTheAspect() {
        assertThat(ImageSpec.parse("cover_100xX.jpg")).isEqualTo(new ImageSpec("100xX.jpg", 100, 0, 'm', "jpg"));
        assertThat(ImageSpec.parse("cover_Xx100.png")).isEqualTo(new ImageSpec("Xx100.png", 0, 100, 'm', "png"));
    }

    /** Perl: the size is read as a number — its leading digits, else 0; no error for any name */
    @Test
    void anOddSizeIsItsLeadingDigits_aSizeTooLargeIsNone() {
        assertThat(ImageSpec.parse("cover_XXx100.png")).isEqualTo(new ImageSpec("XXx100.png", 0, 100, 'm', "png"));
        assertThat(ImageSpec.parse("cover_5Xx1X.png")).isEqualTo(new ImageSpec("5Xx1X.png", 5, 1, 'm', "png"));
        assertThat(ImageSpec.parse("cover_99999999999x100.png"))
                .isEqualTo(new ImageSpec("99999999999x100.png", 0, 100, 'm', "png"));
    }

    @Test
    void theBackgroundIsAcceptedAndIgnored() {
        assertThat(ImageSpec.parse("cover_100x100_m_ff0000.png"))
                .isEqualTo(new ImageSpec("100x100_m_ff0000.png", 100, 100, 'm', "png"));
    }

    @Test
    void withoutSize() {
        assertThat(ImageSpec.parse("cover")).isEqualTo(new ImageSpec("", 0, 0, 'm', null));
        ImageSpec jpg = ImageSpec.parse("cover.jpg");
        assertThat(jpg).isEqualTo(new ImageSpec(".jpg", 0, 0, 'm', "jpg"));
        assertThat(jpg.sized()).isFalse();
        assertThat(ImageSpec.parse("cover_100x100").sized()).isTrue();
    }

    @Test
    void onlyTheLastPartOfAPathCounts() {
        assertThat(ImageSpec.parse("plugins/My_Plugin/html/images/icon_41x41_m.png").width()).isEqualTo(41);
    }

    @Test
    void theGenericImagesArePng() {
        // Perl: $spec =~ s/\.\w+$/.png/
        assertThat(ImageSpec.parse("cover_41x41_m.jpg").withExtension("png"))
                .isEqualTo(new ImageSpec("41x41_m.png", 41, 41, 'm', "png"));
        assertThat(ImageSpec.parse("cover").withExtension("png").extension()).isEqualTo("png");
    }

    @Test
    void theOriginalOfAPath() {
        // Perl: $fullpath =~ s/_${spec}/$ext/
        assertThat(ImageSpec.parse("html/images/radio_41x41_m.png").originalPath("html/images/radio_41x41_m.png"))
                .isEqualTo("html/images/radio.png");
        assertThat(ImageSpec.parse("html/images/radio_41x41_m.jpg").originalPath("html/images/radio_41x41_m.jpg"))
                .isEqualTo("html/images/radio.jpg");
        assertThat(ImageSpec.parse("html/images/radio.png").originalPath("html/images/radio.png"))
                .isEqualTo("html/images/radio.png");
    }
}
