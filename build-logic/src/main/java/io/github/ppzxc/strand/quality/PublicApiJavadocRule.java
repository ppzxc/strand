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
        if (isPublishedSource(path) && !compilationUnit.getPackageName().contains(".internal")) {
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
        return ASTTypeDeclaration.class.isInstance(declaration)
                ? isExposedType(ASTTypeDeclaration.class.cast(declaration))
                : ModifierOwner.class.isInstance(declaration)
                        ? isExposedModifier(ModifierOwner.class.cast(declaration))
                        : isExposedField(declaration);
    }

    private static boolean isExposedType(final ASTTypeDeclaration type) {
        return visible(type) && allEnclosingTypesVisible(type.getEnclosingType());
    }

    private static boolean isExposedModifier(final ModifierOwner owner) {
        return visible(owner) && allEnclosingTypesVisible(owner.getEnclosingType());
    }

    private static boolean isExposedField(final JavadocCommentOwner declaration) {
        return ASTFieldDeclaration.class.isInstance(declaration)
                && isVisibleField(ASTFieldDeclaration.class.cast(declaration));
    }

    private static boolean isVisibleField(final ASTFieldDeclaration field) {
        final ASTModifierList modifiers = field.firstChild(ASTModifierList.class);
        return ((modifiers != null && (modifiers.hasAny(JModifier.PUBLIC) || modifiers.hasAny(JModifier.PROTECTED)))
                        || (field.getEnclosingType() != null
                                && (field.getEnclosingType().isInterface()
                                        || field.getEnclosingType().isAnnotation())))
                && allEnclosingTypesVisible(field.getEnclosingType());
    }

    private static boolean visible(final ModifierOwner owner) {
        final ModifierOwner.Visibility visibility = owner.getVisibility();
        return visibility == ModifierOwner.Visibility.V_PUBLIC || visibility == ModifierOwner.Visibility.V_PROTECTED;
    }

    private static boolean allEnclosingTypesVisible(final @Nullable ASTTypeDeclaration type) {
        ASTTypeDeclaration enclosingType = type;
        boolean allVisible = true;
        while (enclosingType != null && allVisible) {
            allVisible = visible(enclosingType);
            enclosingType = enclosingType.getEnclosingType();
        }
        return allVisible;
    }
}
