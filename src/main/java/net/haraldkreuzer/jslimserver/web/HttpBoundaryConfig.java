package net.haraldkreuzer.jslimserver.web;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpResponse;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.reactor.netty.NettyServerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.web.reactive.config.BlockingExecutionConfigurer;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.netty.NettyPipeline;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Rules of the HTTP boundary that Reactor Netty does not follow on its own.
 *
 * <p>Header names in LMS case: Netty writes the headers it sets itself in lower case ({@code transfer-encoding:
 * chunked}); Squeezer (HTTP client Jetty 9.2) then does not recognise the Cometd stream. The LMS writes canonical
 * names (Perl: HTTP::Headers), so every all-lower-case name is rewritten to {@code Train-Case} right before the
 * response is encoded — names Spring already sets ({@code Content-Type}) stay as they are.
 *
 * <p>Audio without a known length (a radio station, a conversion): the players ask with HTTP/1.0 and read the body
 * up to the end of the connection, like the LMS sends it. Reactor Netty would answer HTTP/1.1 with {@code
 * Transfer-Encoding: chunked} — the chunk lines end up in the audio (an MP3 decoder resyncs, FLAC breaks). A
 * response marked with {@link #RAW_BODY} goes out as HTTP/1.0 without chunking.
 */
@Configuration
public class HttpBoundaryConfig {

    /** Internal header: send this response as HTTP/1.0 with the raw body up to the end of the connection */
    public static final String RAW_BODY = "X-JSlimServer-Raw-Body";

    /** the virtual threads of {@link #blockingScheduler()}, one per task, named http-blocking-&lt;n&gt; */
    private final ExecutorService blockingThreads =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("http-blocking-", 0).factory());

    /**
     * Where the HTTP handlers do their blocking work (JPA, the request dispatcher, file reads): one virtual
     * thread per task instead of boundedElastic. WebFlux stays the thin shell at the boundary.
     *
     * <p>A client that goes away (a page reloaded, a search typed on) cancels its subscription. The work that runs
     * then runs to its end and its answer is dropped — it is never interrupted: {@code fromExecutor} with a plain
     * {@code Executor} (a method reference — Reactor turns an {@code ExecutorService} into {@code
     * fromExecutorService}, whose tasks are cancelled with {@code Future.cancel(true)}). An interrupt during a read
     * of H2 closes the file channel of the whole database (ClosedByInterruptException, then every query fails until
     * a restart).
     */
    @Bean(destroyMethod = "dispose")
    public Scheduler blockingScheduler() {
        return Schedulers.fromExecutor(blockingThreads::execute);
    }

    /**
     * The one rule for the annotated controllers: a synchronous controller method runs on the
     * same virtual threads as {@link #blockingScheduler()}, never on the event loop — a controller may simply be
     * synchronous (H2, tags, ImageIO, files). A method that returns a {@code Mono}/{@code Flux} is not covered (the
     * WebFlux default); a blocking start there goes on {@link #blockingScheduler()} itself (StreamController). The
     * functional routes (JSON-RPC, Cometd) do the same with {@code publishOn}.
     *
     * <p>Not interrupted when the client goes away (see {@link #blockingScheduler()}): WebFlux wraps the
     * executor with {@code Schedulers.fromExecutor}, so it must not be an {@code ExecutorService} — an adapter
     * around {@code execute}. Ordered last, so it also wins over Boot's own setting (its {@code WebFluxConfig}, order
     * 0, sets {@code applicationTaskExecutor} when virtual threads are on).
     */
    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public WebFluxConfigurer blockingControllers() {
        AsyncTaskExecutor executor = new TaskExecutorAdapter(blockingThreads::execute);
        return new WebFluxConfigurer() {
            @Override
            public void configureBlockingExecution(BlockingExecutionConfigurer configurer) {
                configurer.setExecutor(executor);
            }
        };
    }

    @PreDestroy
    void closeBlockingThreads() {
        blockingThreads.shutdown();
    }

    @Bean
    public NettyServerCustomizer lmsHeaderCase() {
        ChannelHandler handler = new LmsHeaderCase();
        // doOnChannelInit runs after Reactor Netty has built its pipeline, so the HTTP/1.1 codec is there.
        // The handler sits behind the codec (towards the tail) and sees each HttpResponse before it is encoded.
        return server -> server.doOnChannelInit((observer, channel, address) -> {
            if (channel.pipeline().get(NettyPipeline.HttpCodec) != null) {
                channel.pipeline().addAfter(NettyPipeline.HttpCodec, "lmsHeaderCase", handler);
            }
        });
    }

    @ChannelHandler.Sharable
    static class LmsHeaderCase extends ChannelOutboundHandlerAdapter {

        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
            if (msg instanceof HttpResponse response) {
                if (response.headers().contains(RAW_BODY)) rawBody(response);
                canonicalize(response.headers());
            }
            super.write(ctx, msg, promise);
        }

        /** No chunking: the encoder then writes the content as it is, the connection closes at the end */
        static void rawBody(HttpResponse response) {
            response.headers().remove(RAW_BODY);
            response.headers().remove(io.netty.handler.codec.http.HttpHeaderNames.TRANSFER_ENCODING);
            response.headers().set(io.netty.handler.codec.http.HttpHeaderNames.CONNECTION, "close");
            response.setProtocolVersion(io.netty.handler.codec.http.HttpVersion.HTTP_1_0);
        }

        static void canonicalize(HttpHeaders headers) {
            if (headers.isEmpty()) return;
            List<Map.Entry<String, String>> entries = headers.entries();
            if (entries.stream().noneMatch(e -> isLowerCase(e.getKey()))) return;
            headers.clear();
            for (Map.Entry<String, String> e : entries) {
                String name = e.getKey();
                headers.add(isLowerCase(name) ? trainCase(name) : name, e.getValue());
            }
        }

        private static boolean isLowerCase(String name) {
            return !name.equals(trainCase(name)) && name.equals(name.toLowerCase());
        }

        /** transfer-encoding → Transfer-Encoding */
        static String trainCase(String name) {
            StringBuilder sb = new StringBuilder(name.length());
            boolean upper = true;
            for (char c : name.toCharArray()) {
                sb.append(upper ? Character.toUpperCase(c) : c);
                upper = c == '-';
            }
            return sb.toString();
        }
    }
}
