package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CoreKnowsNoUsageEnvironmentTest {

    @TempDir
    Path temp;

    private static List<Class<?>> coreClasses() throws Exception {
        File root = new File(Endpoint.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        String packageName = Endpoint.class.getPackage().getName();
        File directory = new File(root, packageName.replace('.', '/'));
        List<Class<?>> classes = new ArrayList<>();
        for (File file : classFiles(directory)) {
            String name = file.getName();
            if (name.endsWith(".class") && !name.equals("package-info.class")) {
                classes.add(Class.forName(packageName + "." + name.replace(".class", "")));
            }
        }
        return classes;
    }

    static File[] classFiles(final File directory) {
        return Objects.requireNonNull(directory.listFiles(), "core class directory could not be listed: " + directory);
    }

    private static boolean mentionsUsageEnvironment(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).contains("websocket");
    }

    @Test
    void noTypeNameMentionsWebSocket() throws Exception {
        assertThat(coreClasses())
                .extracting(Class::getName)
                .noneMatch(CoreKnowsNoUsageEnvironmentTest::mentionsUsageEnvironment);
    }

    @Test
    void noMethodOrConstantNameMentionsWebSocket() throws Exception {
        List<String> names = new ArrayList<>();
        for (Class<?> type : coreClasses()) {
            for (Method method : type.getDeclaredMethods()) {
                names.add(type.getSimpleName() + "." + method.getName());
            }
            for (Class<?> nested : type.getDeclaredClasses()) {
                if (nested.isEnum()) {
                    for (Object constant : nested.getEnumConstants()) {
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
