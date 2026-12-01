package io.github.ppzxc.strand.quality;

import static org.assertj.core.api.Assertions.assertThat;

import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class AllowedJavaCommentsRuleTest {
    private static final String SAMPLE = "Sample.java";

    @Test
    void allowsLicenseAndPublicApiJavadocs() {
        assertThat(violationsAt(SAMPLE, """
                        /* SPDX-License-Identifier: Apache-2.0 */
                        public class Sample {
                          /** Returns a value. */ public String value() { return "ok"; }
                        }
                        """))
                .as("license and public API Javadocs are allowed")
                .isZero();
    }

    @Test
    void allowsLicenseAfterLeadingWhitespace() {
        assertThat(violationsAt(SAMPLE, " \n/* SPDX-License-Identifier: Apache-2.0 */\npublic class Sample {}\n"))
                .as("leading whitespace does not invalidate the license notice")
                .isZero();
    }

    @Test
    void allowsMarkdownJavadocsOnPublicApiDeclarations() {
        assertThat(violationsAt("strand-api/src/main/java/p/Sample.java", """
                        package p;
                        /// Public sample API.
                        public class Sample {
                          /// Returns a value.
                          public String value() { return "ok"; }
                        }
                        """))
                .as("Markdown Javadocs are allowed on public API declarations")
                .isZero();
    }

    @Test
    void rejectsMarkdownJavadocsOnPackagePrivateDeclarations() {
        assertThat(violationsAt(SAMPLE, """
                        public class Sample {
                          /// Internal helper.
                          void helper() {}
                        }
                        """))
                .as("package-private declarations cannot have comments")
                .isOne();
    }

    @Test
    void rejectsImplementationCommentsAndSpotlessToggles() {
        assertThat(new int[] {violationsAt(SAMPLE, "public class Sample { // TODO\n}\n"), violationsAt(SAMPLE, """
                            public class Sample {
                              // spotless:off
                              // spotless:on
                            }
                            """)})
                .as("implementation comments and formatter toggles are rejected")
                .containsExactly(1, 2);
    }

    @Test
    void rejectsPackagePrivateJavadocs() {
        assertThat(violationsAt(SAMPLE, "public class Sample { /** Internal helper. */ void helper() {} }\n"))
                .as("package-private Javadocs are rejected")
                .isOne();
    }

    @Test
    void allowsPackageInfoJavadoc() {
        assertThat(violationsAt(
                        "strand-api/src/main/java/p/package-info.java",
                        "/** Public package documentation. */\npackage p;\n"))
                .as("package-info Javadoc is allowed")
                .isZero();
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
