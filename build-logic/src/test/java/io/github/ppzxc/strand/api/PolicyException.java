package io.github.ppzxc.strand.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.NullMarked;

/// Marks a declaration whose policy exception is checked in build logic tests.
@NullMarked
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
@Repeatable(PolicyExceptions.class)
public @interface PolicyException {
    String rule();

    String reason();

    String approvedBy();

    String reviewBy();
}
