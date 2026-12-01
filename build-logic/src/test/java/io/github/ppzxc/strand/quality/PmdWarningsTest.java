package io.github.ppzxc.strand.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class PmdWarningsTest {
    private final PMDConfiguration configuration;

    PmdWarningsTest() {
        configuration = new PMDConfiguration();
    }

    @Test
    void classScopedThreadSuppressionDoesNotHideAnUnannotatedControl() {
        assertEquals(1, warnings("""
                        @SuppressWarnings("PMD.DoNotUseThreads")
                        @io.github.ppzxc.strand.api.PolicyException(
                                rule = "PMD.DoNotUseThreads",
                                reason = "This class owns the approved thread creation site.",
                                approvedBy = "ppzxc (#512)",
                                reviewBy = "2027-02-23")
                        class ApprovedThreadOwner {
                          void start() { new Thread(() -> {}).start(); }
                        }

                        class UnapprovedThreadOwner {
                          void start() { new Thread(() -> {}).start(); }
                        }
                        """), "only the unannotated control should report DoNotUseThreads");
    }

    private int warnings(final String source) {
        try (PmdAnalysis pmd = PmdAnalysis.create(configuration)) {
            pmd.addRuleSet(pmd.newRuleSetLoader().loadFromResource("category/java/multithreading.xml"));
            pmd.addRuleSet(pmd.newRuleSetLoader().loadFromResource("policy-exception-ruleset.xml"));
            pmd.files().addSourceFile(FileId.fromPathLikeString("ThreadOwner.java"), source);
            return pmd.performAnalysisAndCollectReport().getViolations().size();
        }
    }
}
