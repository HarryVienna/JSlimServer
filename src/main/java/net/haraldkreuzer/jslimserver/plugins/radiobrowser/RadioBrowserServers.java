package net.haraldkreuzer.jslimserver.plugins.radiobrowser;

import net.haraldkreuzer.jslimserver.core.plugin.ConditionalOnPlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The servers of radio-browser.info in DNS: the addresses of {@code all.api.radio-browser.info}, each turned back into
 * its name (HTTPS needs the name); the round-robin name itself when DNS gives no names.
 */
@Component
@ConditionalOnPlugin(value = RadioBrowserPlugin.ID, enabledByDefault = RadioBrowserPlugin.ENABLED_BY_DEFAULT)
public class RadioBrowserServers {

    private static final Logger LOGGER = LoggerFactory.getLogger(RadioBrowserServers.class);

    static final String DNS_NAME = "all.api.radio-browser.info";

    /** The base URLs of the servers */
    public List<URI> find() {
        Set<String> names = new LinkedHashSet<>();
        try {
            for (InetAddress address : InetAddress.getAllByName(DNS_NAME)) {
                String name = address.getCanonicalHostName();
                if (name != null && name.endsWith(".radio-browser.info")) names.add(name);
            }
        } catch (UnknownHostException e) {
            LOGGER.warn("Radio Browser servers not found in DNS: {}", e.getMessage());
        }
        if (names.isEmpty()) names.add(DNS_NAME);
        return names.stream().map(name -> URI.create("https://" + name + "/")).toList();
    }
}
