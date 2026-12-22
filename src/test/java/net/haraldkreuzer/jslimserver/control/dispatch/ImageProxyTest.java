package net.haraldkreuzer.jslimserver.control.dispatch;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The one rule for external images (Perl: Slim::Web::ImageProxy proxiedImage) */
class ImageProxyTest {

    @Test
    void anExternalImageGoesThroughTheProxy_withTheExtensionOfItsUrl() {
        assertThat(ImageProxy.proxiedImage("https://zip.wf/chfm.jpg"))
                .isEqualTo("/imageproxy/https%3A%2F%2Fzip.wf%2Fchfm.jpg/image.jpg");
        assertThat(ImageProxy.proxiedImage("http://x.org/logo.JPEG")).endsWith("/image.jpg");
        assertThat(ImageProxy.proxiedImage("http://x.org/icon?id=1"))
                .isEqualTo("/imageproxy/http%3A%2F%2Fx.org%2Ficon%3Fid%3D1/image.png");
    }

    @Test
    void anythingElseStaysAsItIs() {
        assertThat(ImageProxy.proxiedImage("plugins/RadioBrowser/html/images/radio.png"))
                .isEqualTo("plugins/RadioBrowser/html/images/radio.png");
        assertThat(ImageProxy.proxiedImage("f043f743")).isEqualTo("f043f743");
        assertThat(ImageProxy.proxiedImage("/imageproxy/http%3A%2F%2Fx.org%2Fa.png/image.png"))
                .isEqualTo("/imageproxy/http%3A%2F%2Fx.org%2Fa.png/image.png");
        assertThat(ImageProxy.proxiedImage(null)).isNull();
    }
}
