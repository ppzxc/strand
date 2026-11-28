package io.github.ppzxc.strand.quality;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.sourceforge.pmd.lang.ast.Node;
import net.sourceforge.pmd.lang.java.ast.ASTAnnotation;
import net.sourceforge.pmd.lang.java.ast.ASTBodyDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTCompilationUnit;
import net.sourceforge.pmd.lang.java.ast.ASTMemberValue;
import net.sourceforge.pmd.lang.java.ast.ASTStringLiteral;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;

public final class PolicyExceptionSuppressionRule extends AbstractJavaRule {
    private static final String POLICY_EXCEPTION = "PolicyException";
    private static final String POLICY_EXCEPTIONS = "PolicyExceptions";
    private static final String SUPPRESS_FB_WARNINGS = "SuppressFBWarnings";
    private static final String SUPPRESS_WARNINGS = "SuppressWarnings";

    @Override
    public Object visit(final ASTCompilationUnit compilationUnit, final Object data) {
        final Set<ASTBodyDeclaration> declarations = compilationUnit
                .descendants(ASTAnnotation.class)
                .toStream()
                .filter(annotation -> isSuppression(annotation)
                        || annotation.getSimpleName().equals(POLICY_EXCEPTION)
                        || annotation.getSimpleName().equals(POLICY_EXCEPTIONS))
                .map(PolicyExceptionSuppressionRule::enclosingDeclaration)
                .filter(declaration -> declaration != null)
                .collect(Collectors.toSet());

        for (final ASTBodyDeclaration declaration : declarations) {
            checkDeclaration(declaration, (RuleContext) data);
        }
        return super.visit(compilationUnit, data);
    }

    private static void checkDeclaration(final ASTBodyDeclaration declaration, final RuleContext context) {
        final List<ASTAnnotation> annotations =
                declaration.descendants(ASTAnnotation.class).toList();
        final Map<String, Integer> suppressions = new HashMap<>();
        final Map<String, Integer> exceptions = new HashMap<>();
        boolean invalidException = false;

        for (final ASTAnnotation annotation : annotations) {
            if (enclosingDeclaration(annotation) != declaration) {
                continue;
            }
            if (isSuppression(annotation)) {
                for (final ASTMemberValue value : annotation.getFlatValue("value")) {
                    if (value instanceof ASTStringLiteral) {
                        increment(suppressions, ((ASTStringLiteral) value).getConstValue());
                    } else {
                        increment(suppressions, "<non-literal>");
                    }
                }
            } else if (annotation.getSimpleName().equals(POLICY_EXCEPTION)) {
                final String rule = stringAttribute(annotation, "rule");
                final String reason = stringAttribute(annotation, "reason");
                final String approvedBy = stringAttribute(annotation, "approvedBy");
                final String reviewBy = stringAttribute(annotation, "reviewBy");
                if (rule == null
                        || reason == null
                        || reason.trim().isEmpty()
                        || approvedBy == null
                        || approvedBy.trim().isEmpty()
                        || reviewBy == null
                        || reviewBy.trim().isEmpty()) {
                    invalidException = true;
                }
                if (reviewBy != null) {
                    try {
                        LocalDate.parse(reviewBy);
                    } catch (RuntimeException invalidDate) {
                        invalidException = true;
                    }
                }
                if (rule != null) {
                    increment(exceptions, rule);
                }
            }
        }

        if (invalidException) {
            context.addViolationWithMessage(declaration, "Invalid @PolicyException fields");
        }
        reportDifference(declaration, context, suppressions, exceptions, true);
        reportDifference(declaration, context, exceptions, suppressions, false);
    }

    private static void reportDifference(
            final ASTBodyDeclaration declaration,
            final RuleContext context,
            final Map<String, Integer> actual,
            final Map<String, Integer> expected,
            final boolean missingException) {
        for (final Map.Entry<String, Integer> entry : actual.entrySet()) {
            final int difference = entry.getValue() - expected.getOrDefault(entry.getKey(), 0);
            for (int index = 0; index < difference; index++) {
                final String message = missingException
                        ? "Missing @PolicyException for rule '" + entry.getKey() + "'"
                        : "Unused @PolicyException for rule '" + entry.getKey() + "'";
                context.addViolationWithMessage(declaration, message);
            }
        }
    }

    private static ASTBodyDeclaration enclosingDeclaration(final ASTAnnotation annotation) {
        Node parent = annotation.getParent();
        while (parent != null && !(parent instanceof ASTBodyDeclaration)) {
            parent = parent.getParent();
        }
        return (ASTBodyDeclaration) parent;
    }

    private static boolean isSuppression(final ASTAnnotation annotation) {
        return annotation.getSimpleName().equals(SUPPRESS_WARNINGS)
                || annotation.getSimpleName().equals(SUPPRESS_FB_WARNINGS);
    }

    private static String stringAttribute(final ASTAnnotation annotation, final String name) {
        final ASTMemberValue value = annotation.getAttribute(name);
        return value instanceof ASTStringLiteral ? ((ASTStringLiteral) value).getConstValue() : null;
    }

    private static void increment(final Map<String, Integer> values, final String value) {
        values.put(value, values.getOrDefault(value, 0) + 1);
    }
}
