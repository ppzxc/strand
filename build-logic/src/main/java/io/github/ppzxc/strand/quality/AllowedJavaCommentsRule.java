package io.github.ppzxc.strand.quality;

import java.util.List;
import java.util.Locale;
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
        if (JavadocComment.class.isInstance(comment)) {
            final JavadocCommentOwner owner = JavadocComment.class.cast(comment).getOwner();
            if (owner == null) {
                return false;
            }
            if (ASTPackageDeclaration.class.isInstance(owner)) {
                return root.getAstInfo()
                        .getTextDocument()
                        .getFileId()
                        .getFileName()
                        .equals("package-info.java");
            }
            return isVisibleDeclaration(owner) && allEnclosingTypesVisible((Node) owner);
        }
        return index == 0 && isLeadingLicense(comment, root);
    }

    private static boolean isVisibleDeclaration(final JavadocCommentOwner owner) {
        if (ModifierOwner.class.isInstance(owner)) {
            final ModifierOwner.Visibility visibility =
                    ModifierOwner.class.cast(owner).getVisibility();
            return visibility == ModifierOwner.Visibility.V_PUBLIC
                    || visibility == ModifierOwner.Visibility.V_PROTECTED;
        }
        if (ASTFieldDeclaration.class.isInstance(owner)) {
            final ASTFieldDeclaration field = ASTFieldDeclaration.class.cast(owner);
            final ASTModifierList modifiers = field.firstChild(ASTModifierList.class);
            return (modifiers != null && (modifiers.hasAny(JModifier.PUBLIC) || modifiers.hasAny(JModifier.PROTECTED)))
                    || (field.getEnclosingType() != null
                            && (field.getEnclosingType().isInterface()
                                    || field.getEnclosingType().isAnnotation()));
        }
        return ASTTypeDeclaration.class.isInstance(owner);
    }

    private static boolean allEnclosingTypesVisible(final Node node) {
        final ASTTypeDeclaration enclosingType;
        if (ASTTypeDeclaration.class.isInstance(node)) {
            enclosingType = ASTTypeDeclaration.class.cast(node);
        } else if (JavaNode.class.isInstance(node)) {
            enclosingType = JavaNode.class.cast(node).getEnclosingType();
        } else {
            return true;
        }
        ASTTypeDeclaration type = enclosingType;
        while (type != null) {
            final ModifierOwner.Visibility visibility = type.getVisibility();
            if (visibility != ModifierOwner.Visibility.V_PUBLIC && visibility != ModifierOwner.Visibility.V_PROTECTED) {
                return false;
            }
            type = type.getEnclosingType();
        }
        return true;
    }

    private static boolean isLeadingLicense(final JavaComment comment, final ASTCompilationUnit root) {
        if (!root.getAstInfo()
                .getTextDocument()
                .getText()
                .subSequence(0, comment.getToken().getRegion().getStartOffset())
                .toString()
                .chars()
                .allMatch(Character::isWhitespace)) {
            return false;
        }
        final String text = comment.getText().toString().toLowerCase(Locale.ROOT);
        return text.contains("copyright")
                || text.contains("license")
                || text.contains("spdx-license-identifier")
                || text.contains("all rights reserved");
    }
}
