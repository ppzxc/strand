package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class QueuedRequestOutcomeSpecTest {

    private static final Path SPEC = RequirementIndex.specificationFile();

    private static List<String> lines() throws IOException {
        return Files.readAllLines(SPEC, StandardCharsets.UTF_8);
    }

    private static String section(final String heading) throws IOException {
        final List<String> lines = lines();
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith("#") && lines.get(i).contains(heading)) {
                start = i + 1;
                break;
            }
        }
        assertThat(start).as("절 " + heading).isPositive();
        final StringBuilder out = new StringBuilder();
        for (int i = start; i < lines.size() && !lines.get(i).startsWith("#"); i++) {
            out.append(lines.get(i)).append('\n');
        }
        return out.toString();
    }

    private static List<String> rows(final String text) {
        return Arrays.stream(text.split("\n")).filter(l -> l.startsWith("|")).collect(Collectors.toList());
    }

    private static List<String> linesWith(final String needle) throws IOException {
        return lines().stream().filter(l -> l.contains(needle)).collect(Collectors.toList());
    }

    @Test
    void glossaryDefinesQueuedRequest() throws IOException {
        assertThat(linesWith("**대기열 요청"))
                .as("1.3절 용어 정의")
                .singleElement()
                .asString()
                .contains("3.2.3절");
    }

    @Test
    void closeSentOrReceivedEndsQueuedRequestsAsNotProcessed() throws IOException {
        final List<String> closeRules = linesWith("CLOSE를 보내거나 받으면 그 즉시");
        final List<String> queuedRequests = linesWith("대기열 요청마다");
        assertSoftly(softly -> {
            softly.assertThat(closeRules)
                    .singleElement()
                    .asString()
                    .contains("대기열 요청마다")
                    .contains("로컬 `status` = `UNAVAILABLE`(처리 안 됨)");
            softly.assertThat(queuedRequests).hasSize(1);
        });
    }

    @Test
    void endOfConnectionJudgesCertaintyByRequestStage() throws IOException {
        final String close = section("3.5 연결 종료");
        assertThat(close)
                .contains("쓰기를 시작하기 전이면(CLOSE를 보내거나 받은 때 이 단계였던 요청 포함) 처리 안 됨이다")
                .contains("넘겼으면 결과 모름이다")
                .contains("내 쪽 판단으로 남은 출력을 마저 쓰는 연결 종료");
    }

    @Test
    void cancelRowsSplitAtTheFirstWrittenByte() throws IOException {
        final String reset = section("4.4 스트림 중단");
        final List<String> rows = rows(reset);
        final List<String> beforeWrite =
                rows.stream().filter(l -> l.contains("쓰기를 시작하기 전에")).collect(Collectors.toList());
        final List<String> afterWrite = rows.stream()
                .filter(l -> l.contains("`CANCELLED`") && l.contains("쓰기를 시작한 뒤"))
                .collect(Collectors.toList());
        assertSoftly(softly -> {
            softly.assertThat(beforeWrite)
                    .singleElement()
                    .asString()
                    .contains("`CANCELLED`")
                    .contains("처리 안 됨")
                    .doesNotContain("결과 모름");
            softly.assertThat(afterWrite).singleElement().asString().contains("결과 모름");
            softly.assertThat(reset).doesNotContain("마지막 바이트");
            softly.assertThat(reset).contains("마저 쓴 뒤");
        });
    }

    @Test
    void deadlineBeforeAnyByteWrittenDiscardsFrameWithoutReset() throws IOException {
        final String deadline = section("4.4.1 요청 기한");
        final List<String> resetDeadlineRows = rows(section("4.4 스트림 중단")).stream()
                .filter(l -> l.contains("`DEADLINE_EXCEEDED`"))
                .collect(Collectors.toList());
        assertSoftly(softly -> {
            softly.assertThat(deadline)
                    .contains("쓰기를 시작하기 전이면")
                    .contains("대기열 요청")
                    .contains("`RESET` 없이")
                    .contains("`DEADLINE_EXCEEDED`(처리 안 됨)")
                    .contains("`RESET(CANCEL)`")
                    .contains("`DEADLINE_EXCEEDED`(결과 모름)");
            softly.assertThat(resetDeadlineRows)
                    .singleElement()
                    .asString()
                    .contains("쓰기를 시작한")
                    .contains("결과 모름");
        });
    }

    @Test
    void idlePingIsLimitedToOneOutstanding() throws IOException {
        final String idle = section("3.4.1 유휴 시 PING");
        assertThat(idle).contains("하나만").contains("(SHOULD)").contains("새로 보내지 않는다");
    }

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
