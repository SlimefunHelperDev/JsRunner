package me.matl114.jsrunner.api;

/**
 * Result of an evaluation.
 *
 * <p>{@code value} is converted to plain Java: {@code null}, {@link Boolean}, {@link Long}/{@link Double},
 * {@link String}, {@link java.util.List} (JS arrays), {@link java.util.Map} (JS objects, string keys) or, for
 * host objects, the original Java object. Values deeper/larger than the request limits become their string form.
 *
 * @param ok          true when the script completed without an exception
 * @param value       converted value of the last expression (null when not ok)
 * @param valueType   short type description (e.g. {@code object}, {@code host:java.util.ArrayList})
 * @param output      text written with {@code print}/{@code console.*} during the evaluation
 * @param error       error message (with source location when known), null when ok
 * @param errorStack  guest stack trace, null when ok or unknown
 * @param timedOut    true when cancelled because of the timeout
 * @param millis      wall-clock duration
 */
public record JsResult(
        boolean ok,
        Object value,
        String valueType,
        String output,
        String error,
        String errorStack,
        boolean timedOut,
        long millis) {}
