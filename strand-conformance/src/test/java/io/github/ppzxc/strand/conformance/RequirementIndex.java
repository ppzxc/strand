package io.github.ppzxc.strand.conformance;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class RequirementIndex {

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This parser builds requirements in specification order and is not shared while mutating.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final Map<String, Requirement> requirementsById = new LinkedHashMap<>();

    final List<Problem> problemList = new ArrayList<>();

    static final String SPEC_PROP = "strand.conformance.spec.file";

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The test parser cache is used by the sequential JUnit test engine.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static final Map<Path, RequirementIndex> BY_FILE = new HashMap<>();

    private static final ReentrantLock SPEC_LOCK = new ReentrantLock();

    Optional<String> section = Optional.empty();

    enum Keyword {
        MUST("MUST", true),
        MUST_NOT("MUST NOT", true),
        SHOULD("SHOULD", false),
        SHOULD_NOT("SHOULD NOT", false);

        private final String text;
        private final boolean isMandatory;

        Keyword(final String text, final boolean mandatory) {
            this.text = text;
            this.isMandatory = mandatory;
        }

        boolean mandatory() {
            return isMandatory;
        }

        @SuppressWarnings("PMD.ShortMethodName")
        @PolicyException(
                rule = "PMD.ShortMethodName",
                reason = "This static factory follows the established `of` naming convention for value creation.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        static Keyword of(final String text) {
            for (final Keyword keyword : values()) {
                if (keyword.text.equals(text)) {
                    return keyword;
                }
            }
            throw new IllegalArgumentException(text);
        }
    }

    enum ProblemKind {
        KEYWORD_NO_ANCHOR,

        ANCHORLESS_ITEM,

        ORPHAN_ANCHOR,

        KEYWORD_OUTSIDE,
        DUPLICATE_ANCHOR,

        INVALID_ANCHOR,

        EMPTY_ENUMERATION
    }

    static final class Requirement {
        private final String requirementId;
        private final String sectionName;
        private final Keyword parsedKeyword;

        Requirement(final String requirementId, final String section, final Keyword keyword) {
            this.requirementId = requirementId;
            this.sectionName = section;
            this.parsedKeyword = keyword;
        }

        @SuppressWarnings("PMD.ShortMethodName")
        @PolicyException(
                rule = "PMD.ShortMethodName",
                reason = "The accessor preserves the requirement identifier name used by the specification.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        String id() {
            return requirementId;
        }

        String section() {
            return sectionName;
        }

        Keyword keyword() {
            return parsedKeyword;
        }
    }

    static final class Problem {
        private final ProblemKind problemKind;
        private final int lineNumber;
        private final String detailText;

        Problem(final ProblemKind kind, final int line, final String detail) {
            this.problemKind = kind;
            this.lineNumber = line;
            this.detailText = detail;
        }

        ProblemKind kind() {
            return problemKind;
        }

        int line() {
            return lineNumber;
        }

        String detail() {
            return detailText;
        }

        @Override
        public String toString() {
            return problemKind + " " + lineNumber + "행: " + detailText;
        }
    }

    private RequirementIndex() {}

    static RequirementIndex parse(final String markdown) {
        final RequirementIndex index = new RequirementIndex();
        RequirementScan.scan(index, markdown.split("\r?\n", -1));
        return index;
    }

    static RequirementIndex ofSpecification() {
        SPEC_LOCK.lock();
        try {
            final Path file = specificationFile();
            return BY_FILE.computeIfAbsent(file, RequirementIndex::readSpecification);
        } finally {
            SPEC_LOCK.unlock();
        }
    }

    static Path specificationFile() {
        final String property = System.getProperty(SPEC_PROP);
        @Nullable Path file = null;
        if (property != null) {
            file = Paths.get(property).toAbsolutePath().normalize();
        } else {
            for (Path dir = Paths.get("").toAbsolutePath(); dir != null && file == null; dir = dir.getParent()) {
                final Path candidate = dir.resolve("docs/specification/STRAND_SPECIFICATION.md")
                        .normalize();
                if (Files.exists(candidate)) {
                    file = candidate;
                }
            }
        }
        if (file == null) {
            throw new IllegalStateException("규격 문서를 찾지 못했다. 시스템 프로퍼티 " + SPEC_PROP + "를 준다");
        }
        return file;
    }

    static Path repositoryRoot() {
        return repositoryRoot(specificationFile());
    }

    static Path repositoryRoot(final Path specification) {
        final Path parent = specification.getParent();
        final Path docs = parent == null ? null : parent.getParent();
        if (docs == null || !Objects.equals(String.valueOf(docs.getFileName()), "docs")) {
            throw new IllegalStateException("규격 문서가 docs/specification/ 아래에 있지 않다: " + specification);
        }
        return docs.getParent();
    }

    private static RequirementIndex readSpecification(final Path spec) {
        try {
            return parse(new String(Files.readAllBytes(spec), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Collection<Requirement> requirements() {
        return Collections.unmodifiableCollection(requirementsById.values());
    }

    @Nullable
    Requirement requirement(final String requirementId) {
        return requirementsById.get(requirementId);
    }

    List<String> sectionsOf(final String owner, final List<String> ids) {
        final List<String> sections = new ArrayList<>();
        for (final String requirementId : ids) {
            final Requirement found = requirementsById.get(requirementId);
            if (found == null) {
                throw new AssertionError(owner + "의 요구사항 식별자가 규격에 없다: " + requirementId);
            }
            sections.add(found.section());
        }
        return sections;
    }

    List<Problem> problems() {
        return Collections.unmodifiableList(problemList);
    }
}
