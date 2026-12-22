package net.haraldkreuzer.jslimserver.web;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.config.EnableWebFlux;

import static org.assertj.core.api.Assertions.assertThat;

/** The WebUI from the jar at the root, the paths of the LMS before it (the test WebUI in src/test/resources/webui) */
class WebUiConfigTest {

    /** a path of the LMS, as the controllers have them */
    @RestController
    static class LmsPath {
        @GetMapping("/html/{*path}")
        String html() {
            return "lms";
        }
    }

    @Configuration
    @EnableWebFlux
    @Import({WebUiConfig.class, LmsPath.class})
    static class Server {
    }

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(Server.class);
    private final WebTestClient client = WebTestClient.bindToApplicationContext(context).build();

    @AfterEach
    void close() {
        context.close();
    }

    private String body(String path) {
        return client.get().uri(path).exchange().expectStatus().isOk().expectBody(String.class).returnResult()
                .getResponseBody();
    }

    @Test
    void theRootAndTheRoutesOfTheApp_areItsIndex() {
        assertThat(body("/")).contains("test webui");
        assertThat(body("/albums/5")).contains("<app-root>");
        assertThat(body("/menu/radiobrowser?item=3")).contains("<app-root>");
        client.get().uri("/settings").accept(MediaType.TEXT_HTML).exchange().expectHeader()
                .contentTypeCompatibleWith(MediaType.TEXT_HTML);
    }

    @Test
    void aFileOfTheApp_isTheFile_aMissingOne404() {
        assertThat(body("/main-TEST.js")).contains("console.log");
        client.get().uri("/chunk-missing.js").exchange().expectStatus().isNotFound();
    }

    @Test
    void thePathsOfTheLms_winOverTheApp() {
        assertThat(body("/html/images/artists.png")).isEqualTo("lms");
    }

    @Test
    void aRoute_hasNoFileExtension() {
        assertThat(WebUiConfig.AppRoutes.isRoute("albums/5")).isTrue();
        assertThat(WebUiConfig.AppRoutes.isRoute("")).isTrue();
        assertThat(WebUiConfig.AppRoutes.isRoute("assets/logo.svg")).isFalse();
        assertThat(WebUiConfig.AppRoutes.isRoute("v1.2/albums")).isTrue();
    }
}
