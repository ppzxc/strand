package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class DeadlineRequirementsOfSection441AreCoveredByVectorsNotExcludedTest {

    @Test
    void deadlineRequirementsOfSection441AreCoveredByVectorsNotExcluded() throws IOException {
        final RequirementIndex index = RequirementIndex.ofSpecification();
        final UncoveredRequirements uncovered = UncoveredRequirements.load();
        final Set<String> referenced = RawVectors.referencedRequirements();
        assertSoftly(softly -> {
            int checked = 0;
            for (final RequirementIndex.Requirement requirement : index.requirements()) {
                if (Objects.equals(requirement.section(), "4.4.1")
                        && requirement.keyword().mandatory()) {
                    softly.assertThat(referenced).as(requirement.id()).contains(requirement.id());
                    softly.assertThat(uncovered.ids()).as(requirement.id()).doesNotContain(requirement.id());
                    checked++;
                }
            }
            softly.assertThat(checked).isPositive();
        });
    }
}
