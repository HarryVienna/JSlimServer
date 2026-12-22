package net.haraldkreuzer.jslimserver.core.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The working beans of a plugin that is off are not created; what is off is read from server.yaml at the start */
class ConditionalOnPluginTest {

    static class Worker {
    }

    static class Descriptor {
    }

    static class OffByDefault {
    }

    @Configuration
    static class DemoPlugin {

        @Bean
        Descriptor descriptor() {
            return new Descriptor();
        }

        @Bean
        @ConditionalOnPlugin("demo")
        Worker worker() {
            return new Worker();
        }

        @Bean
        @ConditionalOnPlugin(value = "extra", enabledByDefault = false)
        OffByDefault offByDefault() {
            return new OffByDefault();
        }
    }

    @TempDir
    Path prefs;

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(DemoPlugin.class)
                .withPropertyValues("jslimserver.prefs-dir=" + prefs);
    }

    private void serverYaml(String content) throws IOException {
        Files.writeString(prefs.resolve("server.yaml"), content);
    }

    @Test
    void withoutServerYamlEachPluginHasItsDefault() {
        runner().run(context -> assertThat(context).hasSingleBean(Worker.class).hasSingleBean(Descriptor.class)
                .doesNotHaveBean(OffByDefault.class));
    }

    @Test
    void aPluginOffByDefaultListedAsEnabledIsOn() throws IOException {
        serverYaml("plugins:\n  enabled:\n  - extra\n  disabled: []\n");
        runner().run(context -> assertThat(context).hasSingleBean(OffByDefault.class).hasSingleBean(Worker.class));
    }

    @Test
    void aPluginListedAsDisabledLoadsOnlyItsDescriptor() throws IOException {
        serverYaml("cli:\n  port: 9090\nplugins:\n  disabled:\n  - other\n  - demo\n");
        runner().run(context -> assertThat(context).doesNotHaveBean(Worker.class).hasSingleBean(Descriptor.class));
    }

    @Test
    void otherPluginsDisabledOrNoSectionLeaveItOn() throws IOException {
        serverYaml("plugins:\n  disabled:\n  - other\n");
        runner().run(context -> assertThat(context).hasSingleBean(Worker.class));
        serverYaml("cli:\n  port: 9090\n");
        runner().run(context -> assertThat(context).hasSingleBean(Worker.class));
    }

    @Test
    void aPluginInBothListsIsReadAsTheStoreReadsIt() throws IOException {
        // the store refuses plugins that are on and off at once and takes the defaults: so do the conditions
        serverYaml("plugins:\n  enabled:\n  - extra\n  disabled:\n  - extra\n  - demo\n");
        runner().run(context -> assertThat(context).doesNotHaveBean(OffByDefault.class).hasSingleBean(Worker.class));
    }

    @Test
    void anUnreadableFileLeavesEveryPluginOn() throws IOException {
        serverYaml("plugins: [ disabled: : :\n");
        runner().run(context -> assertThat(context).hasSingleBean(Worker.class));
    }
}
