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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This test-only parser traverses its private scan records within one implementation; no product boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class RequirementIndex {

    private static final Pattern HEADING = Pattern.compile("^#{2,4} (\\d+(?:\\.\\d+)*)\\.?(?:\\s|$)");

    private static final String KEYWORD_TEXT = "(?<![A-Za-z])(MUST NOT|SHOULD NOT|MUST|SHOULD)(?![A-Za-z])";

    private static final Pattern KEYWORD = Pattern.compile(KEYWORD_TEXT);

    private static final Pattern PARENTHESIS = Pattern.compile("\\((모두 )?" + KEYWORD_TEXT + "(?:,[^()]*)?\\)");

    private static final Pattern TOP_HEADING = Pattern.compile("^#{1,2}\\s");
    private static final Pattern HEADING_ANY = Pattern.compile("^#{1,6}\\s");
    private static final Pattern ANCHOR = Pattern.compile("<a id=\"((?i:req-)[^\"]*)\"></a>");
    private static final Pattern ANCHOR_RUN = Pattern.compile("(?:<a id=\"(?i:req-)[^\"]*\"></a>)+");
    private static final Pattern LIST_MARKER = Pattern.compile("^(?:[-*]|\\d+\\.)\\s.*");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\|[\\s:|-]+\\|?$");

    private static final String KEYWORD_DEF = "- MUST, MUST NOT";

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This parser builds requirements in specification order and is not shared while mutating.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<String, Requirement> requirementsById = new LinkedHashMap<>();

    private final List<Problem> problemList = new ArrayList<>();

    static final String SPEC_PROP = "strand.conformance.spec.file";

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The test parser cache is used by the sequential JUnit test engine.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static final Map<Path, RequirementIndex> BY_FILE = new HashMap<>();

    private @Nullable String section;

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
        index.scan(markdown.split("\r?\n", -1));
        return index;
    }

    static synchronized RequirementIndex ofSpecification() {
        final Path file = specificationFile();
        return BY_FILE.computeIfAbsent(file, RequirementIndex::readSpecification);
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

    private static final class ScanState {

        final List<Bracket> brackets = new ArrayList<>();

        final List<String> looseAnchors = new ArrayList<>();

        int outsideKeywords;
    }

    private static final class Bracket {
        final Keyword keyword;
        final boolean lead;
        final List<String> anchors = new ArrayList<>();

        Bracket(final Keyword keyword, final boolean lead) {
            this.keyword = keyword;
            this.lead = lead;
        }
    }

    private void scan(final String... lines) {
        int lineIndex = 0;
        while (lineIndex < lines.length) {
            final String line = lines[lineIndex];
            final Matcher heading = HEADING.matcher(line);
            if (heading.find()) {
                section = heading.group(1);
                lineIndex++;
            } else if (TOP_HEADING.matcher(line).find()) {

                section = null;
                lineIndex++;
            } else if (line.startsWith("```")) {
                lineIndex = skipFence(lines, lineIndex);
            } else if (HEADING_ANY.matcher(line).find() || line.startsWith(KEYWORD_DEF)) {
                lineIndex++;
            } else {
                lineIndex = scanBlock(lines, lineIndex);
            }
        }
    }

    private static int skipFence(final String[] lines, final int open) {
        int lineIndex = open + 1;
        while (lineIndex < lines.length && !lines[lineIndex].startsWith("```")) {
            lineIndex++;
        }
        return Math.min(lineIndex + 1, lines.length);
    }

    private int scanBlock(final String[] lines, final int index) {
        final Keyword lead = scanPlain(lines[index], index);
        final int next;
        if (lead == null) {
            next = index + 1;
        } else {
            next = scanEnumeration(lines, index + 1, lead);
        }
        return next;
    }

    private int scanEnumeration(final String[] lines, final int start, final Keyword lead) {
        int lineIndex = start;
        while (lineIndex < lines.length && Java8Strings.isEmptyAfterTrim(lines[lineIndex])) {
            lineIndex++;
        }
        final int next;
        if (lineIndex < lines.length && lines[lineIndex].trim().startsWith("|")) {
            next = scanTable(lines, lineIndex, lead);
        } else if (lineIndex < lines.length
                && LIST_MARKER.matcher(lines[lineIndex]).matches()) {
            next = scanList(lines, lineIndex, lead);
        } else {
            problem(ProblemKind.EMPTY_ENUMERATION, start - 1, "열거 줄 뒤에 목록이나 표가 없다");
            next = start;
        }
        return next;
    }

    private int scanTable(final String[] lines, final int start, final Keyword lead) {
        int lineIndex = start;
        int row = 0;
        while (lineIndex < lines.length && lines[lineIndex].trim().startsWith("|")) {
            final String line = lines[lineIndex].trim();
            if (row == 1 && TABLE_SEPARATOR.matcher(line).matches()) {
                row++;
                lineIndex++;
                continue;
            }
            if (row == 0) {
                scanPlain(lines[lineIndex], lineIndex);
            } else {
                scanItem(new String[] {lines[lineIndex]}, lineIndex, lead);
            }
            row++;
            lineIndex++;
        }
        return lineIndex;
    }

    private int scanList(final String[] lines, final int start, final Keyword lead) {
        int lineIndex = start;
        while (lineIndex < lines.length && LIST_MARKER.matcher(lines[lineIndex]).matches()) {
            int end = lineIndex + 1;
            while (end < lines.length && continuesItem(lines, end)) {
                end++;
            }

            int last = end;
            while (last > lineIndex + 1 && Java8Strings.isEmptyAfterTrim(lines[last - 1])) {
                last--;
            }
            final String[] item = new String[last - lineIndex];
            System.arraycopy(lines, lineIndex, item, 0, item.length);
            scanItem(item, lineIndex, lead);
            lineIndex = end;
        }
        return lineIndex;
    }

    private static boolean continuesItem(final String[] lines, final int index) {
        final String line = lines[index];
        boolean continues = line.startsWith(" ") || line.startsWith("\t");
        if (Java8Strings.isEmptyAfterTrim(line)) {
            int next = index + 1;
            while (next < lines.length && Java8Strings.isEmptyAfterTrim(lines[next])) {
                next++;
            }
            continues =
                    next < lines.length && lines[next].startsWith(" ") && !Java8Strings.isEmptyAfterTrim(lines[next]);
        }
        return continues;
    }

    private @Nullable Keyword scanPlain(final String line, final int index) {
        final ScanState scan = scanLine(line);
        Keyword lead = null;
        for (final Bracket bracket : scan.brackets) {
            if (bracket.lead) {
                lead = bracket.keyword;
                reportLeadAnchors(bracket, index);
            } else {
                acceptBracket(bracket, index);
            }
        }
        for (final String anchor : scan.looseAnchors) {
            problem(ProblemKind.ORPHAN_ANCHOR, index, "앵커가 놓일 수 없는 자리다: " + anchor);
        }
        record(scan, index);
        return lead;
    }

    private void scanItem(final String[] itemLines, final int firstIndex, final Keyword lead) {
        int anchors = 0;
        boolean reported = false;
        for (int k = 0; k < itemLines.length; k++) {
            final int index = firstIndex + k;
            final ScanState scan = scanLine(itemLines[k]);
            for (final Bracket bracket : scan.brackets) {
                if (bracket.lead) {
                    reportLeadAnchors(bracket, index);
                } else {
                    acceptBracket(bracket, index);
                    anchors += bracket.anchors.size();
                    reported |= bracket.anchors.isEmpty();
                }
            }
            for (final String anchor : scan.looseAnchors) {
                add(anchor, lead, index);
                anchors++;
            }
            record(scan, index);
        }
        if (anchors == 0 && !reported) {
            problem(ProblemKind.ANCHORLESS_ITEM, firstIndex, "열거 항목·표 행에 앵커가 없다");
        }
    }

    private void reportLeadAnchors(final Bracket bracket, final int index) {
        for (final String anchor : bracket.anchors) {
            problem(ProblemKind.ORPHAN_ANCHOR, index, "열거 줄 뒤에는 앵커를 두지 않는다: " + anchor);
        }
    }

    private void acceptBracket(final Bracket bracket, final int index) {
        if (bracket.anchors.isEmpty()) {
            problem(ProblemKind.KEYWORD_NO_ANCHOR, index, "키워드 괄호 뒤에 앵커가 없다: " + bracket.keyword);
        }
        for (final String anchor : bracket.anchors) {
            add(anchor, bracket.keyword, index);
        }
    }

    private void record(final ScanState scan, final int index) {
        for (int k = 0; k < scan.outsideKeywords; k++) {
            problem(ProblemKind.KEYWORD_OUTSIDE, index, "키워드가 괄호 밖에 있다");
        }
    }

    private void add(final String anchorId, final Keyword keyword, final int index) {
        if (Check.REQUIREMENT_ID.matcher(anchorId).matches()) {
            if (section == null) {
                problem(ProblemKind.ORPHAN_ANCHOR, index, "절 제목 앞의 앵커다: " + anchorId);
            } else if (requirementsById.containsKey(anchorId)) {
                problem(ProblemKind.DUPLICATE_ANCHOR, index, "앵커가 두 번 나온다: " + anchorId);
            } else {
                requirementsById.put(anchorId, new Requirement(anchorId, section, keyword));
            }
        } else {
            problem(ProblemKind.INVALID_ANCHOR, index, "식별자 형식이 아니다: " + anchorId);
        }
    }

    private void problem(final ProblemKind kind, final int index, final String detail) {
        problemList.add(new Problem(kind, index + 1, detail));
    }

    private static ScanState scanLine(final String line) {
        final ScanState scan = new ScanState();
        final StringBuilder rest = new StringBuilder(line);
        final boolean[] claimed = new boolean[line.length()];
        final Matcher parenthesis = PARENTHESIS.matcher(line);
        while (parenthesis.find()) {
            final Bracket bracket = new Bracket(Keyword.of(parenthesis.group(2)), parenthesis.group(1) != null);
            blank(rest, parenthesis.start(), parenthesis.end());
            final int end = parenthesis.end();
            final Matcher run = ANCHOR_RUN.matcher(line).region(end, line.length());
            if (run.lookingAt()) {
                final Matcher anchor = ANCHOR.matcher(run.group());
                while (anchor.find()) {
                    bracket.anchors.add(anchor.group(1));
                }
                for (int p = run.start(); p < run.end(); p++) {
                    claimed[p] = true;
                }
            }
            scan.brackets.add(bracket);
        }
        final Matcher anchor = ANCHOR.matcher(line);
        while (anchor.find()) {
            if (!claimed[anchor.start()]) {
                scan.looseAnchors.add(anchor.group(1));
            }
        }
        final Matcher outside = KEYWORD.matcher(rest);
        while (outside.find()) {
            scan.outsideKeywords++;
        }
        return scan;
    }

    private static void blank(final StringBuilder text, final int start, final int end) {
        for (int p = start; p < end; p++) {
            text.setCharAt(p, ' ');
        }
    }
}
