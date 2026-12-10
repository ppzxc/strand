package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class DeadlineRequirementsOfSection441AreCoveredByVectorsNotExcludedTest {

    @Test
    void deadlineRequirementsOfSection441AreCoveredByVectorsNotExcluded() throws IOException {
        final RequirementIndex index = RequirementIndex.ofSpecification();
        final UncoveredRequirements uncovered = UncoveredRequirements.load();
        final Set<String> referenced = RawVectors.referencedRequirements();
        final List<RequirementIndex.Requirement> mandatory = index.requirements().stream()
                .filter(requirement -> Objects.equals(requirement.section(), "4.4.1")
                        && requirement.keyword().mandatory())
                .collect(Collectors.toList());
        assertSoftly(softly -> {
            for (final RequirementIndex.Requirement requirement : mandatory) {
                softly.assertThat(referenced).as(requirement.id()).contains(requirement.id());
                softly.assertThat(uncovered.ids()).as(requirement.id()).doesNotContain(requirement.id());
            }
            softly.assertThat(mandatory).isNotEmpty();
        });
    }
}
