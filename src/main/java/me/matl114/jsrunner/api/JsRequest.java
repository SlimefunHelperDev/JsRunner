package me.matl114.jsrunner.api;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A script evaluation request. Build with {@link #of(String)} and the fluent setters.
 *
 * <ul>
 *   <li>{@code bindings}: host objects exposed as global variables (JsRunner itself adds none).</li>
 *   <li>{@code sessionId}: {@code null} evaluates in a fresh context that is closed afterwards; a non-null id
 *       reuses (or creates) a persistent context so variables survive between calls.</li>
 *   <li>{@code timeoutMillis}: wall-clock limit; the evaluation is cancelled when it is exceeded.</li>
 *   <li>{@code workingDirectory}: base for CommonJS {@code require(...)} and relative file access.</li>
 * </ul>
 */
public final class JsRequest {
    private final String code;
    private String language = "js";
    private String sourceName = "script.js";
    private Path workingDirectory;
    private final Map<String, Object> bindings = new LinkedHashMap<>();
    private String sessionId;
    private long timeoutMillis = 10_000;
    private int maxDepth = 6;
    private int maxItems = 1000;

    private JsRequest(String code) {
        this.code = Objects.requireNonNull(code, "code");
    }

    public static JsRequest of(String code) {
        return new JsRequest(code);
    }

    public JsRequest language(String language) {
        this.language = Objects.requireNonNull(language);
        return this;
    }

    public JsRequest sourceName(String sourceName) {
        this.sourceName = Objects.requireNonNull(sourceName);
        return this;
    }

    public JsRequest workingDirectory(Path dir) {
        this.workingDirectory = dir;
        return this;
    }

    public JsRequest bind(String name, Object value) {
        bindings.put(name, value);
        return this;
    }

    public JsRequest session(String id) {
        this.sessionId = id;
        return this;
    }

    public JsRequest timeoutMillis(long millis) {
        if (millis <= 0) throw new IllegalArgumentException("timeoutMillis must be positive");
        this.timeoutMillis = millis;
        return this;
    }

    /** Limits for converting the result value into Java collections. */
    public JsRequest resultLimits(int maxDepth, int maxItems) {
        this.maxDepth = maxDepth;
        this.maxItems = maxItems;
        return this;
    }

    public String code() {
        return code;
    }

    public String language() {
        return language;
    }

    public String sourceName() {
        return sourceName;
    }

    public Path workingDirectory() {
        return workingDirectory;
    }

    public Map<String, Object> bindings() {
        return bindings;
    }

    public String sessionId() {
        return sessionId;
    }

    public long timeoutMillis() {
        return timeoutMillis;
    }

    public int maxDepth() {
        return maxDepth;
    }

    public int maxItems() {
        return maxItems;
    }
}
