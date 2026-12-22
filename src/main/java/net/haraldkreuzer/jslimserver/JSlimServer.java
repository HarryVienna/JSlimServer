package net.haraldkreuzer.jslimserver;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import java.util.Map;

/**
 * The server (Perl: slimserver.pl). Every module starts itself: the dispatch table when its bean is
 * made (control RequestManager), the ways in of the players, the CLI and the scan of an empty library when the
 * application is ready (core.slimproto DiscoveryServer, core.connect PlayerConnections, control CliServer,
 * core.library.scan LibraryScanner); core.server ServerLifecycle ends it.
 */
@SpringBootApplication
@EnableConfigurationProperties(DataDirectories.class)
public class JSlimServer {

	public static void main(String[] args) {
		SpringApplication app = new SpringApplication(JSlimServer.class);
		// lowest precedence: --jslimserver.data-dir=..., an environment variable or application.yml override it
		app.setDefaultProperties(Map.of("jslimserver.data-dir", DataDirectories.osDefault().toString()));
		app.run(args);
	}
}
