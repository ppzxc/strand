package io.github.ppzxc.strand.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.ppzxc.strand.api.PolicyException;
import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.document.FileId;
import net.sourceforge.pmd.reporting.Report;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This test inspects PMD report objects through their public API to verify custom rule output.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class PolicyExceptionApprovalMultiplicityTest {
    @Test
    void mismatchedApprovalFails() {
        assertEquals(2, violations("""
                        @SuppressWarnings("PMD.Rule")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Other", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "a mismatched approval and suppression are reported");
    }

    @Test
    void everySuppressionMustHaveExactlyOneApproval() {
        assertEquals(1, violations("""
                        @SuppressWarnings({"PMD.Rule", "PMD.Other"})
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Rule", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "an unapproved suppression remains reported");
    }

    @Test
    void duplicateApprovalsForOneSuppressionFail() {
        assertEquals(1, violations("""
                        @SuppressWarnings("PMD.Rule")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Rule", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Rule", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "duplicate approvals are reported");
    }

    @Test
    void unusedApprovalFails() {
        assertEquals(
                1,
                violations(
                        "@io.github.ppzxc.strand.api.PolicyException(rule=\"PMD.Rule\", reason=\"needed\", approvedBy=\"reviewer\", reviewBy=\"2099-12-31\") class Example {}"),
                "an approval without a suppression is reported");
    }

    @Test
    void sameLineSuppressionFindingsRemainDistinct() {
        assertEquals(
                2,
                violations("@SuppressWarnings({\"PMD.Rule\", \"PMD.Other\"}) class Example {}"),
                "same-line suppressions remain separate findings");
    }

    @Test
    void multipleSuppressionValuesCanHaveOneApprovalEach() {
        assertEquals(0, violations("""
                        @SuppressWarnings({"PMD.Rule", "PMD.Other"})
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Rule", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        @io.github.ppzxc.strand.api.PolicyException(rule="PMD.Other", reason="needed", approvedBy="reviewer", reviewBy="2099-12-31")
                        class Example {}
                        """), "each suppressed rule has one matching approval");
    }

    @Test
    void violationsStayAtBlockingPriority() {
        assertEquals(
                1,
                report("@SuppressWarnings(\"PMD.Rule\") class Example {}")
                        .getViolations()
                        .get(0)
                        .getRule()
                        .getPriority()
                        .getPriority(),
                "unapproved suppressions remain blocking findings");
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
