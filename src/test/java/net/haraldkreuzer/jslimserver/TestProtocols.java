package net.haraldkreuzer.jslimserver;

import net.haraldkreuzer.jslimserver.core.input.DigitalInputProtocol;
import net.haraldkreuzer.jslimserver.core.input.LineInProtocol;
import net.haraldkreuzer.jslimserver.core.streaming.FileProtocol;
import net.haraldkreuzer.jslimserver.core.streaming.HttpProtocol;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandler;
import net.haraldkreuzer.jslimserver.core.streaming.ProtocolHandlers;
import net.haraldkreuzer.jslimserver.core.streaming.VolatileProtocol;
import net.haraldkreuzer.jslimserver.core.tones.ToneProtocol;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/** The protocol handlers of the server for tests without Spring */
public final class TestProtocols {

    public static final ProtocolHandlers HANDLERS = of(new FileProtocol(), new HttpProtocol(TestTexts.TRANSLATIONS),
            new ToneProtocol(), new VolatileProtocol(), new LineInProtocol(null), new DigitalInputProtocol(null));

    /** A table of the given handlers, given as beans would be */
    public static ProtocolHandlers of(ProtocolHandler... handlers) {
        Map<String, Object> beans = new LinkedHashMap<>();
        for (int i = 0; i < handlers.length; i++) beans.put("handler" + i, handlers[i]);
        return new ProtocolHandlers(new StaticListableBeanFactory(beans).getBeanProvider(ProtocolHandler.class));
    }

    private TestProtocols() {
    }
}
