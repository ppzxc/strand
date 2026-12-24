package io.github.ppzxc.strand.core;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Assertions;

@SuppressWarnings("PMD.LooseCoupling")
final class CoreArchitectureFixture {

    private CoreArchitectureFixture() {}

    static void verifyDeployedModulesArePresent(final JavaClasses classes) {
        for (final String name : new String[] {
            "io.github.ppzxc.strand.api.Status",
            "io.github.ppzxc.strand.core.StrandVersion",
            "io.github.ppzxc.strand.nio.NioStrandClient",
            "io.github.ppzxc.strand.netty.NettyStrandClient"
        }) {
            Assertions.assertTrue(classes.stream().map(JavaClass::getName).anyMatch(name::equals), name);
        }
    }

    static JavaClasses deployedClasses() {
        final JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("io.github.ppzxc.strand");
        verifyDeployedModulesArePresent(classes);
        return classes;
    }
}
