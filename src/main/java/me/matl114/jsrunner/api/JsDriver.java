package me.matl114.jsrunner.api;

import java.util.Map;
import java.util.Set;

/**
 * Script driver SPI. The GraalVM implementation lives in an isolated class loader; it only exchanges plain Java
 * types ({@link JsRequest}, {@link JsResult}) with the rest of the game. Use {@link JsRunner} rather than this.
 */
public interface JsDriver {
    /** Configures the driver once before first use (e.g. extra Graal options from the config). */
    void init(Map<String, String> extraOptions);

    String name();

    String version();

    /** Installed language ids, e.g. {@code js}. */
    Set<String> languages();

    /** Evaluates on the calling thread. Never throws for script errors; they are reported in the result. */
    JsResult eval(JsRequest request);

    Set<String> sessions();

    boolean closeSession(String id);

    void shutdown();
}
