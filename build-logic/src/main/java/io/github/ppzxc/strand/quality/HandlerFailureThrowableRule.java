package io.github.ppzxc.strand.quality;

import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import org.jspecify.annotations.NullMarked;

/// Validates sanitization of request handler failure log throwables.
@NullMarked
public final class HandlerFailureThrowableRule extends HandlerFailureLogRule {
    @Override
    protected boolean isValid(final ASTMethodDeclaration method) {
        return HandlerFailureLogSupport.hasSanitizedThrowable(method);
    }
}
