package io.github.ppzxc.strand.quality;

import java.util.ArrayList;
import java.util.List;
import net.sourceforge.pmd.lang.ast.Node;
import net.sourceforge.pmd.lang.java.ast.ASTCompilationUnit;
import net.sourceforge.pmd.lang.java.ast.ASTConstructorDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTFieldDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTModifierList;
import net.sourceforge.pmd.lang.java.ast.ASTTypeDeclaration;
import net.sourceforge.pmd.lang.java.ast.JModifier;
import net.sourceforge.pmd.lang.java.ast.JavaNode;
import net.sourceforge.pmd.lang.java.ast.JavadocCommentOwner;
import net.sourceforge.pmd.lang.java.ast.ModifierOwner;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Requires Javadocs on exposed declarations in published source modules.
@NullMarked
public final class PublicApiJavadocRule extends AbstractJavaRule {
    @Override
    public Object visit(final ASTCompilationUnit compilationUnit, final Object data) {
        final String path =
                compilationUnit.getAstInfo().getTextDocument().getFileId().getOriginalPath();
        if (!isPublishedSource(path) || compilationUnit.getPackageName().contains(".internal")) {
            return super.visit(compilationUnit, data);
        }

        final List<JavadocCommentOwner> declarations = new ArrayList<>();
        declarations.addAll(
                compilationUnit.descendants(ASTTypeDeclaration.class).toList());
        declarations.addAll(
                compilationUnit.descendants(ASTMethodDeclaration.class).toList());
        declarations.addAll(
                compilationUnit.descendants(ASTConstructorDeclaration.class).toList());
        declarations.addAll(
                compilationUnit.descendants(ASTFieldDeclaration.class).toList());
        for (final JavadocCommentOwner declaration : declarations) {
            if (isExposed(declaration) && declaration.getJavadocComment() == null) {
                ((RuleContext) data)
                        .addViolationWithMessage((Node) declaration, "Public API declaration requires Javadoc.");
            }
        }
        return super.visit(compilationUnit, data);
    }

    private static boolean isPublishedSource(final String path) {
        return (path.contains("strand-api/src/main/java/")
                        || path.contains("strand-core/src/main/java/")
                        || path.contains("strand-nio/src/main/java/")
                        || path.contains("strand-netty/src/main/java/"))
                && path.contains("src/main/java/");
    }

    private static boolean isExposed(final JavadocCommentOwner declaration) {
        if (ASTTypeDeclaration.class.isInstance(declaration)) {
            final ASTTypeDeclaration type = ASTTypeDeclaration.class.cast(declaration);
            return visible(type) && allEnclosingTypesVisible(type.getEnclosingType());
        }
        if (ModifierOwner.class.isInstance(declaration)) {
            final ModifierOwner owner = ModifierOwner.class.cast(declaration);
            return visible(owner) && allEnclosingTypesVisible(((JavaNode) owner).getEnclosingType());
        }
        if (ASTFieldDeclaration.class.isInstance(declaration)) {
            final ASTFieldDeclaration field = ASTFieldDeclaration.class.cast(declaration);
            final ASTModifierList modifiers = field.firstChild(ASTModifierList.class);
            return ((modifiers != null && (modifiers.hasAny(JModifier.PUBLIC) || modifiers.hasAny(JModifier.PROTECTED)))
                            || (field.getEnclosingType() != null
                                    && (field.getEnclosingType().isInterface()
                                            || field.getEnclosingType().isAnnotation())))
                    && allEnclosingTypesVisible(field.getEnclosingType());
        }
        return false;
    }

    private static boolean visible(final ModifierOwner owner) {
        final ModifierOwner.Visibility visibility = owner.getVisibility();
        return visibility == ModifierOwner.Visibility.V_PUBLIC || visibility == ModifierOwner.Visibility.V_PROTECTED;
    }

    private static boolean allEnclosingTypesVisible(@Nullable ASTTypeDeclaration type) {
        while (type != null) {
            if (!visible(type)) {
                return false;
            }
            type = type.getEnclosingType();
        }
        return true;
    }
}
