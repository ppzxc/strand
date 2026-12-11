package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SpecCoverageTest {

    static final String VECTOR_A = "f.json/a";

    static List<String> uncoveredMandatory(
            final RequirementIndex index,
            final Map<String, List<String>> byVector,
            final UncoveredRequirements exclusions) {
        final Set<String> referenced = RawVectors.referencedIn(byVector);
        final List<String> result = new ArrayList<>();
        for (final RequirementIndex.Requirement requirement : index.requirements()) {
            if (requirement.keyword().mandatory()
                    && !referenced.contains(requirement.id())
                    && !exclusions.ids().contains(requirement.id())) {
                result.add(requirement.id());
            }
        }
        return result;
    }

    static List<String> exclusionProblems(
            final RequirementIndex index,
            final Map<String, List<String>> byVector,
            final UncoveredRequirements exclusions) {
        final List<String> problems = new ArrayList<>(exclusions.problems());
        final Set<String> referenced = RawVectors.referencedIn(byVector);
        for (final String id : exclusions.ids()) {
            final RequirementIndex.Requirement requirement = index.requirement(id);
            if (requirement == null) {
                problems.add("제외 목록의 식별자가 규격에 없다: " + id);
            } else if (!requirement.keyword().mandatory()) {
                problems.add("제외 목록에 " + requirement.keyword() + " 요구사항이 있다: " + id);
            }
            if (referenced.contains(id)) {
                problems.add("제외 목록의 식별자를 벡터가 가리킨다. 줄을 지운다: " + id);
            }
        }
        return problems;
    }

    @Test
    void everyMandatoryRequirementIsCoveredByAVectorOrExcluded() throws IOException {
        assertThat(uncoveredMandatory(index(), RawVectors.requirementsByKey(), UncoveredRequirements.load()))
                .as("벡터가 가리키지 않는 MUST·MUST NOT 요구사항. 벡터를 추가하거나 uncovered-requirements.txt에 범주와 사유를 붙여 올린다")
                .isEmpty();
    }

    @Test
    void exclusionsAreWellFormedMandatoryRequirementsNoVectorCovers() throws IOException {
        assertThat(exclusionProblems(index(), RawVectors.requirementsByKey(), UncoveredRequirements.load()))
                .isEmpty();
    }

    static void assertRequirement(
            final SoftAssertions softly,
            final RequirementIndex index,
            final String requirementId,
            final String section,
            final RequirementIndex.Keyword keyword) {
        final RequirementIndex.Requirement requirement = index.requirement(requirementId);
        softly.assertThat(requirement).as(requirementId).isNotNull();
        softly.assertThat(requirement.section()).as(requirementId + " 절").isEqualTo(section);
        softly.assertThat(requirement.keyword()).as(requirementId + " 키워드").isEqualTo(keyword);
    }

    static RequirementIndex index() {
        return RequirementIndex.ofSpecification();
    }

    static List<String> deletedRequirementIds() throws IOException {
        return UncoveredRequirements.dataLines("/deleted-requirement-ids.txt");
    }

    static List<String> unknownReferences(final RequirementIndex index, final Map<String, List<String>> byVector) {
        final List<String> problems = new ArrayList<>();
        for (final Map.Entry<String, List<String>> vector : byVector.entrySet()) {
            for (final String id : vector.getValue()) {
                if (index.requirement(id) == null) {
                    problems.add(vector.getKey() + "의 requirements가 규격에 없는 식별자를 가리킨다: " + id);
                }
            }
        }
        return problems;
    }

    static List<String> nonMandatoryReferences(final RequirementIndex index, final Map<String, List<String>> byVector) {
        final List<String> problems = new ArrayList<>();
        for (final Map.Entry<String, List<String>> vector : byVector.entrySet()) {
            for (final String id : vector.getValue()) {
                final RequirementIndex.Requirement requirement = index.requirement(id);
                if (requirement != null && !requirement.keyword().mandatory()) {
                    problems.add(vector.getKey() + "의 requirements가 " + requirement.keyword() + " 요구사항을 가리킨다: " + id);
                }
            }
        }
        return problems;
    }

    static List<String> revivedDeletedIds(
            final RequirementIndex index,
            final Map<String, List<String>> byVector,
            final UncoveredRequirements exclusions,
            final List<String> deleted) {
        final List<String> problems = new ArrayList<>();
        for (final String id : deleted) {
            if (index.requirement(id) != null) {
                problems.add("지운 식별자가 규격 앵커로 다시 나온다: " + id);
            }
            for (final Map.Entry<String, List<String>> vector : byVector.entrySet()) {
                if (vector.getValue().contains(id)) {
                    problems.add("지운 식별자를 " + vector.getKey() + "의 requirements가 가리킨다: " + id);
                }
            }
            if (exclusions.ids().contains(id)) {
                problems.add("지운 식별자가 제외 목록에 나온다: " + id);
            }
        }
        return problems;
    }
}
