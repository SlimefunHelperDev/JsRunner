package me.matl114.jsrunner.driver;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import me.matl114.jsrunner.api.JsDriver;
import me.matl114.jsrunner.api.JsRequest;
import me.matl114.jsrunner.api.JsResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.SourceSection;
import org.graalvm.polyglot.Value;

/**
 * GraalVM driver. Context setup follows JsMacros CE's {@code GraalLanguageDefinition}: one shared {@link Engine}
 * (interpreter-only warning disabled), contexts with full host access, experimental options, a working directory
 * and CommonJS {@code require}. Unlike JsMacros no libraries, events or helper wrappers are bound: only the
 * caller's bindings.
 */
public final class GraalDriver implements JsDriver {
    private static final int MAX_OUTPUT = 1 << 20;

    private Engine engine;
    private Map<String, String> extraOptions = Map.of();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "JsRunner-watchdog");
        t.setDaemon(true);
        return t;
    });

    private static final class Session {
        final Context context;
        final CapturingOutput out;

        Session(Context context, CapturingOutput out) {
            this.context = context;
            this.out = out;
        }
    }

    /** Output stream whose target buffer is swapped per evaluation. */
    private static final class CapturingOutput extends OutputStream {
        volatile ByteArrayOutputStream target = new ByteArrayOutputStream();

        @Override
        public void write(int b) {
            ByteArrayOutputStream t = target;
            if (t.size() < MAX_OUTPUT) t.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            ByteArrayOutputStream t = target;
            int room = MAX_OUTPUT - t.size();
            if (room > 0) t.write(b, off, Math.min(len, room));
        }
    }

    @Override
    public synchronized void init(Map<String, String> extraOptions) {
        if (engine != null) return;
        this.extraOptions = extraOptions == null ? Map.of() : Map.copyOf(extraOptions);
        engine = Engine.newBuilder().option("engine.WarnInterpreterOnly", "false").build();
    }

    @Override
    public String name() {
        return "graalvm-polyglot";
    }

    @Override
    public String version() {
        return engine.getVersion();
    }

    @Override
    public Set<String> languages() {
        return new LinkedHashSet<>(engine.getLanguages().keySet());
    }

    private Context build(JsRequest req, CapturingOutput out) {
        Context.Builder b = Context.newBuilder()
                .engine(engine)
                .allowAllAccess(true)
                .allowNativeAccess(true)
                .allowExperimentalOptions(true)
                .hostClassLoader(GraalDriver.class.getClassLoader())
                .out(out)
                .err(out);
        for (Map.Entry<String, String> e : extraOptions.entrySet()) {
            try {
                b.option(e.getKey(), e.getValue());
            } catch (IllegalArgumentException ex) {
                // invalid option: ignored, like JsMacros (which logs it)
            }
        }
        if (req.workingDirectory() != null) {
            b.currentWorkingDirectory(req.workingDirectory().toAbsolutePath());
            if ("js".equals(req.language())) {
                b.option("js.commonjs-require", "true");
                b.option("js.commonjs-require-cwd", req.workingDirectory().toAbsolutePath().toString());
            }
        }
        return b.build();
    }

    @Override
    public JsResult eval(JsRequest req) {
        long start = System.nanoTime();
        if (!engine.getLanguages().containsKey(req.language())) {
            return new JsResult(false, null, null, "", "Language '" + req.language() + "' is not installed; available: "
                    + engine.getLanguages().keySet(), null, false, 0);
        }
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(GraalDriver.class.getClassLoader());
        boolean fresh = req.sessionId() == null;
        Session session;
        try {
            if (fresh) {
                CapturingOutput out = new CapturingOutput();
                session = new Session(build(req, out), out);
            } else {
                session = sessions.computeIfAbsent(req.sessionId(), id -> {
                    CapturingOutput out = new CapturingOutput();
                    return new Session(build(req, out), out);
                });
            }
        } catch (RuntimeException e) {
            thread.setContextClassLoader(previous);
            return new JsResult(false, null, null, "", "Could not create a script context: " + e, null, false,
                    (System.nanoTime() - start) / 1_000_000);
        }
        synchronized (session) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            session.out.target = buffer;
            AtomicBoolean timedOut = new AtomicBoolean();
            ScheduledFuture<?> timer = watchdog.schedule(() -> {
                timedOut.set(true);
                cancel(session, fresh, req.sessionId());
            }, req.timeoutMillis(), TimeUnit.MILLISECONDS);
            try {
                Value bindings = session.context.getBindings(req.language());
                req.bindings().forEach(bindings::putMember);
                Value v = session.context.eval(
                        Source.newBuilder(req.language(), req.code(), req.sourceName()).buildLiteral());
                Object value = convert(v, 0, req);
                String type = typeOf(v);
                return new JsResult(true, value, type, text(buffer), null, null, false,
                        (System.nanoTime() - start) / 1_000_000);
            } catch (PolyglotException e) {
                boolean cancelled = timedOut.get() || e.isCancelled() || e.isInterrupted();
                String message = cancelled ? "Timed out after " + req.timeoutMillis() + " ms" : describe(e);
                return new JsResult(false, null, null, text(buffer), message, stack(e), cancelled,
                        (System.nanoTime() - start) / 1_000_000);
            } catch (RuntimeException e) {
                return new JsResult(false, null, null, text(buffer), e.toString(), null, timedOut.get(),
                        (System.nanoTime() - start) / 1_000_000);
            } finally {
                timer.cancel(false);
                if (fresh) {
                    try {
                        session.context.close(true);
                    } catch (RuntimeException ignored) {
                        // already closed by the watchdog
                    }
                }
                thread.setContextClassLoader(previous);
            }
        }
    }

    private void cancel(Session session, boolean fresh, String id) {
        try {
            if (fresh) {
                session.context.close(true);
            } else {
                // Keep the session's state: interrupt the running evaluation only.
                session.context.interrupt(Duration.ofSeconds(5));
            }
        } catch (Exception e) {
            // could not interrupt in time: hard-cancel and drop the session
            try {
                session.context.close(true);
            } catch (RuntimeException ignored) {
                // nothing more to do
            }
            if (id != null) sessions.remove(id);
        }
    }

    // ---------------------------------------------------------------- conversion

    private static Object convert(Value v, int depth, JsRequest req) {
        if (v == null || v.isNull()) return null;
        if (v.isHostObject()) return v.asHostObject();
        if (v.isProxyObject()) return v.asProxyObject();
        if (v.isBoolean()) return v.asBoolean();
        if (v.isNumber()) return v.fitsInLong() ? (Object) v.asLong() : (Object) v.asDouble();
        if (v.isString()) return v.asString();
        if (v.isDate() || v.isTime() || v.isInstant() || v.isDuration() || v.canExecute() || v.isException()) {
            return v.toString();
        }
        if (depth >= req.maxDepth()) return v.toString();
        if (v.hasArrayElements()) {
            long n = Math.min(v.getArraySize(), req.maxItems());
            List<Object> list = new ArrayList<>((int) n);
            for (long i = 0; i < n; i++) list.add(convert(v.getArrayElement(i), depth + 1, req));
            return list;
        }
        if (v.hasMembers()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (String key : v.getMemberKeys()) {
                if (map.size() >= req.maxItems()) break;
                map.put(key, convert(v.getMember(key), depth + 1, req));
            }
            return map;
        }
        return v.toString();
    }

    private static String typeOf(Value v) {
        if (v.isNull()) return "null";
        if (v.isHostObject()) {
            Object o = v.asHostObject();
            return "host:" + (o == null ? "null" : o.getClass().getName());
        }
        if (v.isBoolean()) return "boolean";
        if (v.isNumber()) return "number";
        if (v.isString()) return "string";
        if (v.canExecute()) return "function";
        if (v.hasArrayElements()) return "array";
        Value meta = v.getMetaObject();
        return meta != null ? meta.getMetaSimpleName() : "object";
    }

    private static String describe(PolyglotException e) {
        StringBuilder sb = new StringBuilder();
        if (e.isHostException()) {
            Throwable host = e.asHostException();
            sb.append("Java exception: ").append(host);
        } else {
            sb.append(e.getMessage());
        }
        SourceSection loc = e.getSourceLocation();
        if (loc != null && loc.isAvailable()) {
            sb.append(" (").append(loc.getSource().getName()).append(':').append(loc.getStartLine());
            if (loc.hasColumns()) sb.append(':').append(loc.getStartColumn());
            sb.append(')');
        }
        return sb.toString();
    }

    private static String stack(PolyglotException e) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (PolyglotException.StackFrame f : e.getPolyglotStackTrace()) {
            if (!f.isGuestFrame()) continue;
            if (n++ >= 20) break;
            sb.append("at ").append(f).append('\n');
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static String text(ByteArrayOutputStream b) {
        return b.toString(StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- sessions

    @Override
    public Set<String> sessions() {
        return new LinkedHashSet<>(sessions.keySet());
    }

    @Override
    public boolean closeSession(String id) {
        Session s = sessions.remove(id);
        if (s == null) return false;
        try {
            s.context.close(true);
        } catch (RuntimeException ignored) {
            // already closed
        }
        return true;
    }

    @Override
    public void shutdown() {
        for (String id : sessions()) closeSession(id);
        watchdog.shutdownNow();
        if (engine != null) engine.close();
    }
}
