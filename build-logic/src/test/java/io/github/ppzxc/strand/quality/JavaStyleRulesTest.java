package io.github.ppzxc.strand.quality;

import static org.assertj.core.api.Assertions.assertThat;

import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class JavaStyleRulesTest {
    private static final String SAMPLE = "Sample.java";

    @Test
    void requiresJavadocOnPublicApiDeclarations() {
        assertThat(violationsAt(
                        "strand-api/src/main/java/p/Sample.java",
                        "package p;\npublic class Sample {\n  public String value() { return \"ok\"; }\n}\n"))
                .as("public API type and method each require Javadoc")
                .isEqualTo(2);
    }

    @Test
    void excludesInternalPackagesFromPublicApiJavadocRule() {
        assertThat(violationsAt(
                        "strand-core/src/main/java/p/internal/Sample.java",
                        "package p.internal;\npublic class Sample {}\n"))
                .as("internal packages are outside the published API gate")
                .isZero();
    }

    @Test
    void requiresJavadocForImplicitlyPublicInterfaceFields() {
        assertThat(violationsAt(
                        "strand-api/src/main/java/p/Sample.java",
                        "package p;\npublic interface Sample { String VALUE = \"ok\"; }\n"))
                .as("implicitly public interface and field require Javadoc")
                .isEqualTo(2);
    }

    @Test
    void rejectsWildcardImportsAndBadNames() {
        assertThat(violationsAt(SAMPLE, """
                        import java.util.*;
                        class badName {
                          void bad_method() {}
                        }
                        """))
                .as("wildcard imports and invalid Java names are reported")
                .isEqualTo(3);
    }

    @Test
    void rejectsStaticWildcardImports() {
        assertThat(violations("import static java.util.Collections.*;\nclass Sample {}\n"))
                .as("static wildcard imports are reported")
                .isOne();
    }

    private static int violations(final String source) {
        return violationsAt(SAMPLE, source);
    }

    private static int violationsAt(final String path, final String source) {
        return report(path, source).getViolations().size();
    }

    private static Report report(final String path, final String source) {
        final PMDConfiguration configuration = new PMDConfiguration();
        try (PmdAnalysis pmd = PmdAnalysis.create(configuration)) {
            pmd.addRuleSet(pmd.newRuleSetLoader().loadFromResource("java-style-ruleset.xml"));
            pmd.files().addSourceFile(FileId.fromPathLikeString(path), source);
            return pmd.performAnalysisAndCollectReport();
        }
    }
}
