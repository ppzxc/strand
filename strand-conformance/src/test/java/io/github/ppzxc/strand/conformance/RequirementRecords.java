package io.github.ppzxc.strand.conformance;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "The anchor recorder chains keyword matchers and scan-record fields while recording one requirement.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class RequirementRecords {

    private static final String KEYWORD_TEXT = "(?<![A-Za-z])(MUST NOT|SHOULD NOT|MUST|SHOULD)(?![A-Za-z])";

    private static final Pattern KEYWORD = Pattern.compile(KEYWORD_TEXT);

    private static final Pattern PARENTHESIS = Pattern.compile("\\((모두 )?" + KEYWORD_TEXT + "(?:,[^()]*)?\\)");

    private static final Pattern ANCHOR = Pattern.compile("<a id=\"((?i:req-)[^\"]*)\"></a>");
    private static final Pattern ANCHOR_RUN = Pattern.compile("(?:<a id=\"(?i:req-)[^\"]*\"></a>)+");

    private RequirementRecords() {}

    static final class ScanState {

        final List<Bracket> brackets = new ArrayList<>();

        final List<String> looseAnchors = new ArrayList<>();

        int outsideKeywords;
    }

    static final class Bracket {
        final RequirementIndex.Keyword keyword;
        final boolean lead;
        final List<String> anchors = new ArrayList<>();

        Bracket(final RequirementIndex.Keyword keyword, final boolean lead) {
            this.keyword = keyword;
            this.lead = lead;
        }
    }

    static RequirementIndex.@Nullable Keyword scanPlain(
            final RequirementIndex parsed, final String line, final int index) {
        final ScanState scan = scanLine(line);
        RequirementIndex.Keyword lead = null;
        for (final Bracket bracket : scan.brackets) {
            if (bracket.lead) {
                lead = bracket.keyword;
                reportLeadAnchors(parsed, bracket, index);
            } else {
                acceptBracket(parsed, bracket, index);
            }
        }
        for (final String anchor : scan.looseAnchors) {
            problem(parsed, RequirementIndex.ProblemKind.ORPHAN_ANCHOR, index, "앵커가 놓일 수 없는 자리다: " + anchor);
        }
        record(parsed, scan, index);
        return lead;
    }

    static void scanItem(
            final RequirementIndex parsed,
            final String[] itemLines,
            final int firstIndex,
            final RequirementIndex.Keyword lead) {
        int anchors = 0;
        boolean reported = false;
        for (int k = 0; k < itemLines.length; k++) {
            final int index = firstIndex + k;
            final ScanState scan = scanLine(itemLines[k]);
            for (final Bracket bracket : scan.brackets) {
                if (bracket.lead) {
                    reportLeadAnchors(parsed, bracket, index);
                } else {
                    acceptBracket(parsed, bracket, index);
                    anchors += bracket.anchors.size();
                    reported |= bracket.anchors.isEmpty();
                }
            }
            for (final String anchor : scan.looseAnchors) {
                add(parsed, anchor, lead, index);
                anchors++;
            }
            record(parsed, scan, index);
        }
        if (anchors == 0 && !reported) {
            problem(parsed, RequirementIndex.ProblemKind.ANCHORLESS_ITEM, firstIndex, "열거 항목·표 행에 앵커가 없다");
        }
    }

    private static void reportLeadAnchors(final RequirementIndex parsed, final Bracket bracket, final int index) {
        for (final String anchor : bracket.anchors) {
            problem(parsed, RequirementIndex.ProblemKind.ORPHAN_ANCHOR, index, "열거 줄 뒤에는 앵커를 두지 않는다: " + anchor);
        }
    }

    private static void acceptBracket(final RequirementIndex parsed, final Bracket bracket, final int index) {
        if (bracket.anchors.isEmpty()) {
            problem(
                    parsed,
                    RequirementIndex.ProblemKind.KEYWORD_NO_ANCHOR,
                    index,
                    "키워드 괄호 뒤에 앵커가 없다: " + bracket.keyword);
        }
        for (final String anchor : bracket.anchors) {
            add(parsed, anchor, bracket.keyword, index);
        }
    }

    private static void record(final RequirementIndex parsed, final ScanState scan, final int index) {
        for (int k = 0; k < scan.outsideKeywords; k++) {
            problem(parsed, RequirementIndex.ProblemKind.KEYWORD_OUTSIDE, index, "키워드가 괄호 밖에 있다");
        }
    }

    private static void add(
            final RequirementIndex parsed,
            final String anchorId,
            final RequirementIndex.Keyword keyword,
            final int index) {
        final boolean validId = Check.REQUIREMENT_ID.matcher(anchorId).matches();
        final boolean inSection = parsed.section.isPresent();
        if (validId && inSection && parsed.requirementsById.containsKey(anchorId)) {
            problem(parsed, RequirementIndex.ProblemKind.DUPLICATE_ANCHOR, index, "앵커가 두 번 나온다: " + anchorId);
        } else if (validId && inSection) {
            parsed.requirementsById.put(
                    anchorId, new RequirementIndex.Requirement(anchorId, parsed.section.get(), keyword));
        } else if (validId) {
            problem(parsed, RequirementIndex.ProblemKind.ORPHAN_ANCHOR, index, "절 제목 앞의 앵커다: " + anchorId);
        } else {
            problem(parsed, RequirementIndex.ProblemKind.INVALID_ANCHOR, index, "식별자 형식이 아니다: " + anchorId);
        }
    }

    static void problem(
            final RequirementIndex parsed,
            final RequirementIndex.ProblemKind kind,
            final int index,
            final String detail) {
        parsed.problemList.add(new RequirementIndex.Problem(kind, index + 1, detail));
    }

    private static ScanState scanLine(final String line) {
        final ScanState scan = new ScanState();
        final StringBuilder rest = new StringBuilder(line);
        final boolean[] claimed = new boolean[line.length()];
        final Matcher parenthesis = PARENTHESIS.matcher(line);
        while (parenthesis.find()) {
            final Bracket bracket = bracketAt(parenthesis);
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

    private static Bracket bracketAt(final Matcher parenthesis) {
        return new Bracket(RequirementIndex.Keyword.of(parenthesis.group(2)), parenthesis.group(1) != null);
    }
}
