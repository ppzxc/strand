package io.github.ppzxc.strand.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NullnessImportRuleTest {
    @Test
    void allowsJSpecifyNullnessImportsAndUnrelatedAnnotations() {
        assertEquals(0, violations("""
                        import org.jspecify.annotations.NullMarked;
                        import org.jspecify.annotations.Nullable;
                        import javax.annotation.processing.Generated;
                        class Sample {}
                        """));
    }

    @Test
    void rejectsLegacyNullableAndNotNullImports() {
        assertEquals(3, violations("""
                        import javax.annotation.Nullable;
                        import org.jetbrains.annotations.NotNull;
                        import org.springframework.lang.Nullable;
                        class Sample {}
                        """));
    }

    private static long violations(final String source) {
        return report(source).getViolations().stream()
                .filter(violation -> violation.getRule().getName().equals("NUL-002"))
                .count();
    }

    private static Report report(final String source) {
        try (PmdAnalysis pmd = PmdAnalysis.create(new PMDConfiguration())) {
            pmd.addRuleSet(pmd.newRuleSetLoader().loadFromResource("java-style-ruleset.xml"));
            pmd.files().addSourceFile(FileId.fromPathLikeString("Sample.java"), source);
            return pmd.performAnalysisAndCollectReport();
        }
    }
}
