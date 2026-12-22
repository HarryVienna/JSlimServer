package net.haraldkreuzer.jslimserver;

import net.haraldkreuzer.jslimserver.core.firmware.FirmwareFiles;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.nio.file.Path;

/** Firmware files of a folder of a test instead of the server's own */
public final class TestFirmware {

    private TestFirmware() {
    }

    /** The firmware files in this folder: the loader gives the folder for the server's location */
    public static FirmwareFiles in(Path folder) {
        return new FirmwareFiles(new DefaultResourceLoader() {
            @Override
            public Resource getResource(String location) {
                return new FileSystemResource(folder.toAbsolutePath() + "/");
            }
        });
    }
}
