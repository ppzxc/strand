package io.github.ppzxc.strand.quality;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.sourceforge.pmd.lang.ast.Node;
import net.sourceforge.pmd.lang.java.ast.ASTMethodCall;
import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class HandlerFailureLogSupport {
    private HandlerFailureLogSupport() {}

    static boolean hasApprovedMessage(final ASTMethodDeclaration method) {
        final ASTMethodCall loggerCall = loggerCall(method);
        return loggerCall != null && loggerCall.getArguments().size() == 3 && approvedMessage(method, loggerCall);
    }

    private static boolean approvedMessage(final ASTMethodDeclaration method, final ASTMethodCall loggerCall) {
        final List<String> arguments = loggerCall.getArguments().toStream().toList(HandlerFailureLogSupport::source);
        final Set<String> calls = method.descendants(ASTMethodCall.class)
                .toStream()
                .map(ASTMethodCall::getMethodName)
                .collect(Collectors.toSet());
        return Objects.equals(arguments.get(0), "Level.WARNING")
                && Objects.equals(arguments.get(1), "\"받은 요청 핸들러가 예외를 던졌다(type=\" + request.type() + \")\"")
                && calls.stream()
                        .allMatch(call -> Objects.equals(call, "log")
                                || Objects.equals(call, "type")
                                || Objects.equals(call, "sanitizedFailure"))
                && calls.contains("log")
                && calls.contains("type");
    }

    static boolean hasSanitizedThrowable(final ASTMethodDeclaration method) {
        final ASTMethodCall loggerCall = loggerCall(method);
        return loggerCall != null
                && loggerCall.getArguments().size() == 3
                && Objects.equals(source(loggerCall.getArguments().get(2)), "sanitizedFailure(failure)");
    }

    private static @Nullable ASTMethodCall loggerCall(final ASTMethodDeclaration method) {
        final List<ASTMethodCall> calls = method.descendants(ASTMethodCall.class)
                .filter(call -> {
                    final Node qualifier = call.getQualifier();
                    return Objects.equals(call.getMethodName(), "log")
                            && qualifier != null
                            && Objects.equals(source(qualifier), "LOGGER");
                })
                .toList();
        return calls.size() == 1 ? calls.get(0) : null;
    }

    private static String source(final Node node) {
        return node.getTextDocument()
                .sliceOriginalText(node.getTextRegion())
                .toString()
                .replaceAll("\\s+", " ")
                .trim();
    }
}
