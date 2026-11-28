package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoreKnowsNoUsageEnvironmentTest {

    @TempDir
    Path temp;

    private static List<Class<?>> coreClasses() throws Exception {
        final File root = new File(Endpoint.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        final String packageName = Endpoint.class.getPackage().getName();
        final File directory = new File(root, packageName.replace('.', '/'));
        final List<Class<?>> classes = new ArrayList<>();
        for (final File file : classFiles(directory)) {
            final String name = file.getName();
            if (name.endsWith(".class") && !name.equals("package-info.class")) {
                classes.add(Class.forName(packageName + "." + name.replace(".class", "")));
            }
        }
        return classes;
    }

    static File[] classFiles(final File directory) {
        return Objects.requireNonNull(directory.listFiles(), "core class directory could not be listed: " + directory);
    }

    private static boolean mentionsUsageEnvironment(final String name) {
        return name.toLowerCase(Locale.ROOT).contains("websocket");
    }

    @Test
    void noTypeNameMentionsWebSocket() throws Exception {
        assertThat(coreClasses())
                .extracting(Class::getName)
                .noneMatch(CoreKnowsNoUsageEnvironmentTest::mentionsUsageEnvironment);
    }

    @Test
    void noMethodOrConstantNameMentionsWebSocket() throws Exception {
        final List<String> names = new ArrayList<>();
        for (final Class<?> type : coreClasses()) {
            for (final Method method : type.getDeclaredMethods()) {
                names.add(type.getSimpleName() + "." + method.getName());
            }
            for (final Class<?> nested : type.getDeclaredClasses()) {
                if (nested.isEnum()) {
                    for (final Object constant : nested.getEnumConstants()) {
                        names.add(nested.getSimpleName() + "." + constant);
                    }
                }
            }
        }
        assertThat(names).isNotEmpty().noneMatch(CoreKnowsNoUsageEnvironmentTest::mentionsUsageEnvironment);
    }

    @Test
    void classFilesRejectsAMissingDirectory() {
        assertThatThrownBy(() -> classFiles(temp.resolve("missing").toFile()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining(temp.resolve("missing").toFile().toString());
    }

    @Test
    void outboundMessageHasOnlyBytes() {
        assertThat(OutboundMessage.class.getDeclaredClasses()).isEmpty();
        assertThat(OutboundMessage.class.getDeclaredMethods())
                .extracting(Method::getName)
                .doesNotContain("kind");
    }
}
