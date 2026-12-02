package io.github.ppzxc.strand.quality;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.sourceforge.pmd.lang.ast.Node;
import net.sourceforge.pmd.lang.java.ast.ASTCompilationUnit;
import net.sourceforge.pmd.lang.java.ast.ASTFieldDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTModifierList;
import net.sourceforge.pmd.lang.java.ast.ASTPackageDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTTypeDeclaration;
import net.sourceforge.pmd.lang.java.ast.JModifier;
import net.sourceforge.pmd.lang.java.ast.JavaComment;
import net.sourceforge.pmd.lang.java.ast.JavaNode;
import net.sourceforge.pmd.lang.java.ast.JavadocComment;
import net.sourceforge.pmd.lang.java.ast.JavadocCommentOwner;
import net.sourceforge.pmd.lang.java.ast.ModifierOwner;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Allows only license notices and Javadocs on exposed declarations.
@NullMarked
public final class AllowedJavaCommentsRule extends AbstractJavaRule {
    @Override
    public Object visit(final ASTCompilationUnit compilationUnit, final Object data) {
        final List<JavaComment> comments = compilationUnit.getComments();
        for (int index = 0; index < comments.size(); index++) {
            final JavaComment comment = comments.get(index);
            if (allowed(comment, index, compilationUnit)) {
                continue;
            }
            ((RuleContext) data)
                    .addViolationWithPosition(
                            comment,
                            compilationUnit.getAstInfo(),
                            comment.getReportLocation(),
                            "Only a leading license notice or Javadoc on an exposed declaration is allowed.");
        }
        return super.visit(compilationUnit, data);
    }

    private static boolean allowed(final JavaComment comment, final int index, final ASTCompilationUnit root) {
        return JavadocComment.class.isInstance(comment)
                ? allowedJavadoc(JavadocComment.class.cast(comment), root)
                : index == 0 && isLeadingLicense(comment, root);
    }

    private static boolean allowedJavadoc(final JavadocComment comment, final ASTCompilationUnit root) {
        final JavadocCommentOwner owner = comment.getOwner();
        return owner != null
                && (ASTPackageDeclaration.class.isInstance(owner)
                        ? Objects.equals(
                                root.getAstInfo().getTextDocument().getFileId().getFileName(), "package-info.java")
                        : isVisibleDeclaration(owner) && allEnclosingTypesVisible((Node) owner));
    }

    private static boolean isVisibleDeclaration(final JavadocCommentOwner owner) {
        return ModifierOwner.class.isInstance(owner)
                ? isVisibleModifier(ModifierOwner.class.cast(owner))
                : ASTFieldDeclaration.class.isInstance(owner)
                        ? isVisibleField(ASTFieldDeclaration.class.cast(owner))
                        : ASTTypeDeclaration.class.isInstance(owner);
    }

    private static boolean isVisibleModifier(final ModifierOwner owner) {
        final ModifierOwner.Visibility visibility = owner.getVisibility();
        return visibility == ModifierOwner.Visibility.V_PUBLIC || visibility == ModifierOwner.Visibility.V_PROTECTED;
    }

    private static boolean isVisibleField(final ASTFieldDeclaration field) {
        final ASTModifierList modifiers = field.firstChild(ASTModifierList.class);
        return (modifiers != null && (modifiers.hasAny(JModifier.PUBLIC) || modifiers.hasAny(JModifier.PROTECTED)))
                || (field.getEnclosingType() != null
                        && (field.getEnclosingType().isInterface()
                                || field.getEnclosingType().isAnnotation()));
    }

    private static boolean allEnclosingTypesVisible(final Node node) {
        @Nullable
        ASTTypeDeclaration type = ASTTypeDeclaration.class.isInstance(node)
                ? ASTTypeDeclaration.class.cast(node)
                : JavaNode.class.isInstance(node) ? JavaNode.class.cast(node).getEnclosingType() : null;
        boolean allVisible = true;
        while (type != null && allVisible) {
            final ModifierOwner.Visibility visibility = type.getVisibility();
            allVisible = visibility == ModifierOwner.Visibility.V_PUBLIC
                    || visibility == ModifierOwner.Visibility.V_PROTECTED;
            type = type.getEnclosingType();
        }
        return allVisible;
    }

    private static boolean isLeadingLicense(final JavaComment comment, final ASTCompilationUnit root) {
        final boolean startsAtBeginning = root.getAstInfo()
                .getTextDocument()
                .getText()
                .subSequence(0, comment.getToken().getRegion().getStartOffset())
                .toString()
                .chars()
                .allMatch(Character::isWhitespace);
        final String text = comment.getText().toString().toLowerCase(Locale.ROOT);
        return startsAtBeginning
                && (text.contains("copyright")
                        || text.contains("license")
                        || text.contains("spdx-license-identifier")
                        || text.contains("all rights reserved"));
    }
}
