package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Application response status codes used by the Strand protocol. */
@NullMarked
@SuppressWarnings({"PMD.DataClass", "PMD.LongVariable", "PMD.ShortVariable"})
@PolicyException(
        rule = "PMD.DataClass",
        reason = "This is a protocol status constant namespace, not a data object.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.LongVariable",
        reason = "Public status identifiers are standardized API names and changing them breaks callers.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.ShortVariable",
        reason = "OK is the established public status identifier and cannot be expanded without breaking callers.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class Status {
    /** Request completed successfully. */
    public static final int OK = 0;
    /** Request was cancelled. */
    public static final int CANCELLED = 1;
    /** Request failed for an unspecified reason. */
    public static final int UNKNOWN = 2;
    /** Request arguments were invalid. */
    public static final int INVALID_ARGUMENT = 3;
    /** Request deadline expired. */
    public static final int DEADLINE_EXCEEDED = 4;
    /** Requested resource was not found. */
    public static final int NOT_FOUND = 5;
    /** Resource already exists. */
    public static final int ALREADY_EXISTS = 6;
    /** Caller lacks permission. */
    public static final int PERMISSION_DENIED = 7;
    /** A required resource limit was exhausted. */
    public static final int RESOURCE_EXHAUSTED = 8;
    /** Request preconditions were not met. */
    public static final int FAILED_PRECONDITION = 9;
    /** Request was aborted. */
    public static final int ABORTED = 10;
    /** Requested value is outside the supported range. */
    public static final int OUT_OF_RANGE = 11;
    /** Requested operation is not implemented. */
    public static final int UNIMPLEMENTED = 12;
    /** An internal error occurred. */
    public static final int INTERNAL = 13;
    /** Service is unavailable. */
    public static final int UNAVAILABLE = 14;
    /** Unrecoverable data loss occurred. */
    public static final int DATA_LOSS = 15;
    /** Caller is not authenticated. */
    public static final int UNAUTHENTICATED = 16;

    private Status() {}
}
