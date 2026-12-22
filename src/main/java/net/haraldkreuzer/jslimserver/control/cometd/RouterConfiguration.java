package net.haraldkreuzer.jslimserver.control.cometd;


import net.haraldkreuzer.jslimserver.control.jsonrpc.JsonRpcHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

import static org.springframework.web.reactive.function.server.RequestPredicates.GET;
import static org.springframework.web.reactive.function.server.RequestPredicates.POST;

@Configuration
public class RouterConfiguration {

    @Bean
    public RouterFunction<ServerResponse> cometdRoutes(CometdHandler handler, JsonRpcHandler jsonRpcHandler) {
        // Perl: Slim::Web::Cometd init — addRawFunction('/cometd') matches as a prefix. Squeezer sends
        // /meta/unsubscribe and /meta/disconnect to /cometd/unsubscribe and /cometd/disconnect.
        // "/cometd/**" also matches "/cometd" itself.
        return RouterFunctions.route(POST("/cometd/**"), handler::handleCometd)
                // Perl: Slim::Web::Pages->addRawFunction('jsonrpc.js', \&handleURI)
                .andRoute(POST("/jsonrpc.js"), jsonRpcHandler::handleURI)
                // Perl: handleURI reads the body whatever the method — the WiiM sends GET with a body
                .andRoute(GET("/jsonrpc.js"), jsonRpcHandler::handleURI);
    }
}