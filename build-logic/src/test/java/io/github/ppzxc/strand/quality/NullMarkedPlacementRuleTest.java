package io.github.ppzxc.strand.quality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.junit.jupiter.api.Test;

class NullMarkedPlacementRuleTest {
    @Test
    void allowsPackageNullMarked() {
        assertThat(violations("@NullMarked\npackage p;\n")).isZero();
    }

    @Test
    void rejectsTypeAndExecutableNullMarked() {
        assertThat(violations("@NullMarked\nclass Sample {}")).isEqualTo(1);
        assertThat(violations("@NullMarked\ninterface Sample {}")).isEqualTo(1);
        assertThat(violations("@NullMarked\nenum Sample { A }")).isEqualTo(1);
        assertThat(violations("@NullMarked\nrecord Sample(int value) {}")).isEqualTo(1);
        assertThat(violations("@NullMarked\n@interface Sample {}")).isEqualTo(1);
        assertThat(violations("class Sample { @NullMarked void run() {} }")).isEqualTo(1);
        assertThat(violations("class Sample { @NullMarked Sample() {} }")).isEqualTo(1);
        assertThat(violations("class Sample { @org.jspecify.annotations.NullMarked void run() {} }"))
                .isEqualTo(1);
    }

    @Test
    void rejectsNestedAndMultipleTypeAnnotations() {
        assertThat(violations("class Sample { @NullMarked static class Nested {} }"))
                .isEqualTo(1);
        assertThat(violations("@NullMarked class Sample { @NullMarked void run() {} }"))
                .isEqualTo(2);
    }

    @Test
    void ignoresUnrelatedAnnotations() {
        assertThat(violations("@Deprecated\nclass Sample { @Deprecated void run() {} }"))
                .isZero();
    }

    private static long violations(final String source) {
        return report(source).getViolations().stream()
                .filter(violation -> Objects.equals(violation.getRule().getName(), "NullMarkedPlacement"))
                .count();
    }

    private static Report report(final String source) {
        try (PmdAnalysis pmd = PmdAnalysis.create(new PMDConfiguration())) {
            PmdRuleSetFiles.add(pmd, "java-style-ruleset.xml");
            pmd.files().addSourceFile(FileId.fromPathLikeString("package-info.java"), source);
            return pmd.performAnalysisAndCollectReport();
        }
    }
}
