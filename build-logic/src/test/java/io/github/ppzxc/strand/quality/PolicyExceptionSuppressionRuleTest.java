package io.github.ppzxc.strand.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class PolicyExceptionSuppressionRuleTest {
    @Test
    void matchingApprovalOnSameDeclarationPasses() {
        assertEquals(0, violations("""
                        @SuppressWarnings("PMD.Rule")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Rule", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "matching same-declaration approval passes");
    }

    @Test
    void matchingApprovalForSpotBugsSuppressionPassesWithoutTreatingJustificationAsRule() {
        assertEquals(0, violations("""
                        @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value="DMI_RANDOM_USED_ONLY_ONCE", justification="seeded golden model")
                        @io.github.ppzxc.strand.api.PolicyException(rule="DMI_RANDOM_USED_ONLY_ONCE", reason="seeded sequence is part of the golden model", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "a SpotBugs justification is not treated as another rule");
    }

    @Test
    void missingApprovalForSpotBugsSuppressionFails() {
        assertEquals(
                1,
                violations(
                        "@edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value=\"DMI_RANDOM_USED_ONLY_ONCE\", justification=\"seeded golden model\") class Example {}"),
                "an unapproved SpotBugs suppression is reported");
    }

    @Test
    void multipleSpotBugsRulesEachHaveAnApproval() {
        assertEquals(0, violations("""
                        @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value={"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_64BIT_PRIMITIVE"}, justification="owner-thread policy")
                        @io.github.ppzxc.strand.api.PolicyException(rule="AT_STALE_THREAD_WRITE_OF_PRIMITIVE", reason="field is owner confined", approvedBy="reviewer", reviewBy="2099-12-31")
                        @io.github.ppzxc.strand.api.PolicyException(rule="AT_NONATOMIC_64BIT_PRIMITIVE", reason="field is owner confined", approvedBy="reviewer", reviewBy="2099-12-31")
                        class SpotBugsExample {}
                        """), "each suppressed SpotBugs rule needs its own approval");
    }

    @Test
    void missingApprovalForOneSpotBugsRuleFails() {
        assertEquals(1, violations("""
                        @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value={"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_64BIT_PRIMITIVE"}, justification="owner-thread policy")
                        @io.github.ppzxc.strand.api.PolicyException(rule="AT_STALE_THREAD_WRITE_OF_PRIMITIVE", reason="field is owner confined", approvedBy="reviewer", reviewBy="2099-12-31")
                        class SpotBugsExample {}
                        """), "the unapproved SpotBugs rule is reported");
    }

    @Test
    void missingApprovalFails() {
        assertEquals(1, violations("@SuppressWarnings(\"PMD.Rule\") class Example {}"), "missing approval is reported");
    }

    @Test
    void blankPolicyExceptionReasonIsRejected() {
        assertEquals(1, violations("""
                        @SuppressWarnings("PMD.Rule")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Rule", reason=" \t", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "blank exception reasons are rejected");
    }

    @Test
    void malformedApprovalDoesNotHideOtherMatchingExceptions() {
        assertEquals(1, violations("""
                        @SuppressWarnings({"PMD.First", "PMD.Second"})
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.First", reason="invalid date fixture", approvedBy="reviewer", reviewBy="not-a-date")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Second", reason="valid fixture", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "only the malformed approval is reported");
    }

    private static int violations(final String source) {
        return report(source).getViolations().size();
    }

    private static Report report(final String source) {
        try (PmdAnalysis pmd = PmdAnalysis.create(new PMDConfiguration())) {
            pmd.addRuleSet(pmd.newRuleSetLoader().loadFromResource("policy-exception-ruleset.xml"));
            pmd.files().addSourceFile(FileId.fromPathLikeString("Example.java"), source);
            return pmd.performAnalysisAndCollectReport();
        }
    }
}
