package me.matl114.jsrunner;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.Stream;
import me.matl114.jsrunner.api.JsDriver;
import me.matl114.jsrunner.api.JsRunner;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Installs the JsRunner driver loader. The GraalVM jars and the driver jar are stored under
 * {@code META-INF/jsrunner/libs} inside this mod, extracted to {@code <game dir>/jsrunner/libs/<version>} and
 * loaded in a dedicated {@link URLClassLoader} whose parent is the mod class loader, so scripts can still see
 * Minecraft and mod classes while Graal stays isolated from Fabric's class path.
 */
public final class JsRunnerMod implements ModInitializer {
    public static final String MOD_ID = "jsrunner";
    public static final Logger LOGGER = LoggerFactory.getLogger("JsRunner");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** config/jsrunner.json */
    public static final class Config {
        public boolean preload = true;
        public Map<String, String> extraGraalOptions = new LinkedHashMap<>();

        /**
         * Use Truffle's fallback runtime (sets the JVM-wide system property {@code truffle.UseFallbackRuntime}).
         * Every Truffle copy in a JVM (e.g. JsRunner and JsMacros' Graal extension, in separate class loaders)
         * otherwise tries to load the native {@code truffleattach} library, which works only for the first
         * loader. On a stock JDK without the Graal JIT both runtimes only interpret, so nothing is lost.
         */
        public boolean useFallbackRuntime = true;
    }

    @Override
    public void onInitialize() {
        Config config = loadConfig();
        if (config.useFallbackRuntime && System.getProperty("truffle.UseFallbackRuntime") == null) {
            // Main entrypoints run before client entrypoints, so this precedes JsMacros' Graal startup too.
            System.setProperty("truffle.UseFallbackRuntime", "true");
        }
        JsRunner.installLoader(() -> loadDriver(config));
        if (config.preload) {
            Thread t = new Thread(() -> {
                try {
                    JsDriver d = JsRunner.driver();
                    LOGGER.info("JsRunner ready: {} {} languages={}", d.name(), d.version(), d.languages());
                } catch (Throwable e) {
                    LOGGER.error("JsRunner driver failed to load", e);
                }
            }, "JsRunner-preload");
            t.setDaemon(true);
            t.start();
        }
    }

    private static Config loadConfig() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("jsrunner.json");
        Config c = new Config();
        try {
            if (Files.exists(file)) {
                Config read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Config.class);
                if (read != null) c = read;
            }
            if (c.extraGraalOptions == null) c.extraGraalOptions = new LinkedHashMap<>();
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(c), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Failed to read/write {}, using defaults", file, e);
        }
        return c;
    }

    private static JsDriver loadDriver(Config config) {
        long start = System.currentTimeMillis();
        ModContainer mod = FabricLoader.getInstance().getModContainer(MOD_ID).orElseThrow();
        String version = mod.getMetadata().getVersion().getFriendlyString();
        Path source = mod.findPath("META-INF/jsrunner/libs")
                .orElseThrow(() -> new IllegalStateException("META-INF/jsrunner/libs missing from the JsRunner jar"));
        Path target = FabricLoader.getInstance().getGameDir().resolve("jsrunner").resolve("libs").resolve(version);
        List<URL> urls = new ArrayList<>();
        try {
            Files.createDirectories(target);
            try (Stream<Path> s = Files.list(source)) {
                for (Path jar : s.filter(p -> p.getFileName().toString().endsWith(".jar")).sorted().toList()) {
                    Path out = target.resolve(jar.getFileName().toString());
                    if (!Files.exists(out) || Files.size(out) != Files.size(jar)) {
                        Files.copy(jar, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                    urls.add(out.toUri().toURL());
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Could not extract JsRunner libraries to " + target, e);
        }
        URLClassLoader loader = new URLClassLoader("jsrunner-graal", urls.toArray(URL[]::new),
                JsRunnerMod.class.getClassLoader());
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            JsDriver driver = ServiceLoader.load(JsDriver.class, loader).findFirst()
                    .orElseThrow(() -> new IllegalStateException("No JsDriver implementation in " + target));
            driver.init(config.extraGraalOptions);
            LOGGER.info("JsRunner driver loaded from {} ({} jars) in {} ms", target, urls.size(),
                    System.currentTimeMillis() - start);
            return driver;
        } finally {
            thread.setContextClassLoader(previous);
        }
    }
}
