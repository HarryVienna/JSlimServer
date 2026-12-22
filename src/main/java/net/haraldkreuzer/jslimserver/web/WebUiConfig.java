package net.haraldkreuzer.jslimserver.web;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.config.ResourceHandlerRegistry;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.reactive.resource.PathResourceResolver;
import reactor.core.publisher.Mono;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;

/**
 * The WebUI from the jar: the built Angular app under {@code classpath:/webui/} at the root of the server. A path
 * without a file extension is a route of the app (/albums/5, /settings) and gets its {@code index.html}, so a reload
 * or a bookmark opens the app there; a missing file stays 404.
 * <p>
 * The paths of the LMS (/jsonrpc.js, /cometd, /music, /html, /plugins, /stream, /firmware, /imageproxy) win: the
 * resources come after the controllers and the routes. Without a built WebUI (the tests, a build without it) the
 * root has nothing, as before.
 */
@Configuration
public class WebUiConfig implements WebFluxConfigurer {

    static final String LOCATION = "classpath:/webui/";

    /** the root: the resources do not answer an empty path, so the app's start page has its own route */
    @Bean
    public RouterFunction<ServerResponse> webUiRoot() {
        Resource index = new ClassPathResource("webui/index.html");
        return RouterFunctions.route(GET("/"),
                request -> index.exists()
                        ? ServerResponse.ok().contentType(MediaType.TEXT_HTML).bodyValue(index)
                        : ServerResponse.notFound().build());
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations(LOCATION)
                .resourceChain(true)
                .addResolver(new AppRoutes());
    }

    /** A file of the app, else for a route of the app (no file extension) its index.html */
    static final class AppRoutes extends PathResourceResolver {
        @Override
        protected Mono<Resource> getResource(String resourcePath, Resource location) {
            return super.getResource(resourcePath, location).switchIfEmpty(Mono.defer(() -> isRoute(resourcePath)
                    ? super.getResource("index.html", location) : Mono.empty()));
        }

        /** the last part of the path has no dot: no file but a route of the app */
        static boolean isRoute(String path) {
            return !path.substring(path.lastIndexOf('/') + 1).contains(".");
        }
    }
}
