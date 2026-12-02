package io.github.ppzxc.strand.quality;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

/// Checks that recorded policy exceptions have not passed their review dates.
@NullMarked
public final class PolicyExceptionArchRule {
    private static final String EXCEPTION_NAME = "io.github.ppzxc.strand.api.PolicyException";
    private static final String EXCEPTIONS_NAME = "io.github.ppzxc.strand.api.PolicyExceptions";
    private static final String CORE_EXCEPTION = "io.github.ppzxc.strand.core.PolicyException";
    private static final String CORE_EXCEPTIONS = "io.github.ppzxc.strand.core.PolicyExceptions";

    private PolicyExceptionArchRule() {}

    public static ArchRule rule(final LocalDate today) {
        return classes().should(notHaveExpiredExceptions(today));
    }

    private static ArchCondition<JavaClass> notHaveExpiredExceptions(final LocalDate today) {
        return new NotExpiredExceptions(today);
    }

    private static final class NotExpiredExceptions extends ArchCondition<JavaClass> {
        private final LocalDate today;

        private NotExpiredExceptions(final LocalDate today) {
            super("not have expired @PolicyException annotations");
            this.today = today;
        }

        @Override
        public void check(final JavaClass item, final ConditionEvents events) {
            Stream.concat(
                            Stream.of(item.getAnnotations()),
                            Stream.concat(
                                    item.getMethods().stream().map(JavaMember::getAnnotations),
                                    Stream.concat(
                                            item.getConstructors().stream().map(JavaMember::getAnnotations),
                                            item.getFields().stream().map(JavaMember::getAnnotations))))
                    .flatMap(annotations -> annotations.stream())
                    .flatMap(PolicyExceptionArchRule::policyExceptions)
                    .forEach(annotation -> checkReviewDate(item, annotation, today, events));
        }
    }

    private static Stream<JavaAnnotation<?>> policyExceptions(final JavaAnnotation<?> annotation) {
        final String annotationName = annotation.getRawType().getName();
        final Stream<JavaAnnotation<?>> exceptions;
        if (Objects.equals(annotationName, EXCEPTION_NAME)
                || Objects.equals(annotationName, CORE_EXCEPTION)
                || Objects.equals(annotationName, "io.github.ppzxc.strand.core.internal.PolicyException")) {
            exceptions = Stream.of(annotation);
        } else if (Objects.equals(annotationName, EXCEPTIONS_NAME)
                || Objects.equals(annotationName, CORE_EXCEPTIONS)
                || Objects.equals(annotationName, "io.github.ppzxc.strand.core.internal.PolicyExceptions")) {
            exceptions =
                    Arrays.stream((JavaAnnotation<?>[]) annotation.get("value").get());
        } else {
            exceptions = Stream.empty();
        }
        return exceptions;
    }

    private static void checkReviewDate(
            final JavaClass item,
            final JavaAnnotation<?> annotation,
            final LocalDate today,
            final ConditionEvents events) {
        final String reviewBy = annotation.get("reviewBy").get().toString();
        final LocalDate date = LocalDate.parse(reviewBy);
        final boolean expired = today.isAfter(date);
        events.add(new SimpleConditionEvent(
                item, !expired, item.getName() + " has expired @PolicyException reviewBy=" + reviewBy));
    }
}
