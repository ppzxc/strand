package io.github.ppzxc.strand.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.NullMarked;

/** Container for repeated {@link PolicyException} declarations. */
@NullMarked
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
public @interface PolicyExceptions {
    /** Returns the approved exceptions recorded on one declaration. */
    PolicyException[] value();
}
