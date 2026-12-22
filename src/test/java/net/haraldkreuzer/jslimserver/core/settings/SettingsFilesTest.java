package net.haraldkreuzer.jslimserver.core.settings;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class SettingsFilesTest {

    record Login(String user, @Secret @Size(min = 8) String password) {
    }

    record Account(String name, @Valid Login login, @Valid Login backup) {
    }

    private static final Account DEFAULTS = new Account("me", new Login("u", "defaultpw"),
            new Login("b", "backuppw0"));

    @TempDir
    Path dir;

    private final Logger logger = (Logger) LoggerFactory.getLogger(SettingsFiles.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void listen() {
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void stopListening() {
        logger.detachAppender(log);
    }

    /** An invalid secret in the file is set back to its default; the log tells which, but neither value */
    @Test
    void anInvalidSecretIsNotWrittenToTheLog() throws IOException {
        Path file = dir.resolve("account.yaml");
        Files.writeString(file, """
                name: Harald
                login:
                  user: harald
                  password: hunter2
                backup: topsecret-but-no-mapping
                """);

        Account loaded = new SettingsFiles(Validation.buildDefaultValidatorFactory().getValidator())
                .load(file, Account.class, DEFAULTS, null);

        assertThat(loaded.login().password()).isEqualTo("defaultpw");
        assertThat(loaded.backup()).isEqualTo(DEFAULTS.backup());
        String logged = String.join("\n", log.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(logged).contains("login.password").contains("backup")
                .doesNotContain("hunter2").doesNotContain("defaultpw")
                .doesNotContain("topsecret").doesNotContain("backuppw0");
    }
}
