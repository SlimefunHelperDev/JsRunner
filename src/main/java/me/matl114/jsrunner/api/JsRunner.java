package me.matl114.jsrunner.api;

import java.util.Set;
import java.util.function.Supplier;

/**
 * Entry point for other mods.
 *
 * <pre>{@code
 * if (FabricLoader.getInstance().isModLoaded("jsrunner")) {
 *     JsResult r = JsRunner.eval(JsRequest.of("1 + 2").bind("mc", MinecraftClient.getInstance()));
 * }
 * }</pre>
 *
 * The driver is loaded lazily (or preloaded in the background at startup); the first call may block while the
 * GraalVM engine starts.
 */
public final class JsRunner {
    private static volatile Supplier<JsDriver> loader;
    private static volatile JsDriver driver;
    private static volatile Throwable loadError;

    private JsRunner() {}

    /** Called by the JsRunner mod at startup. */
    public static void installLoader(Supplier<JsDriver> driverLoader) {
        loader = driverLoader;
    }

    /** Loads the driver if needed. Throws {@link IllegalStateException} if it cannot be loaded. */
    public static JsDriver driver() {
        JsDriver d = driver;
        if (d != null) return d;
        synchronized (JsRunner.class) {
            if (driver != null) return driver;
            if (loadError != null) throw new IllegalStateException("JsRunner driver failed to load: " + loadError, loadError);
            Supplier<JsDriver> l = loader;
            if (l == null) throw new IllegalStateException("JsRunner is not initialized (mod not loaded yet?)");
            try {
                driver = l.get();
            } catch (Throwable t) {
                loadError = t;
                throw new IllegalStateException("JsRunner driver failed to load: " + t, t);
            }
            return driver;
        }
    }

    public static boolean isLoaded() {
        return driver != null;
    }

    /** The failure from loading the driver, or null. */
    public static Throwable loadError() {
        return loadError;
    }

    public static JsResult eval(JsRequest request) {
        return driver().eval(request);
    }

    public static Set<String> sessions() {
        return driver().sessions();
    }

    public static boolean closeSession(String id) {
        return driver().closeSession(id);
    }
}
