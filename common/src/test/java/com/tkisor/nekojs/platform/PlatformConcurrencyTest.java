package com.tkisor.nekojs.platform;

import com.tkisor.nekojs.api.nbt.NbtBinaryCodec;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldKind;
import com.tkisor.nekojs.api.registry.RegistryQueryService;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Concurrency safety of the platform-level lazy singletons.
 *
 * <p>Covers two behaviours:
 * <ul>
 *   <li>Synchronized double-checked locking in {@link NekoJSPaths#get()}: concurrent first calls
 *       run {@code fromGameDir(Platform.getGameDir())} exactly once.</li>
 *   <li>Synchronized double-init guard in {@link Platform#init(IPlatform)}: one concurrent init
 *       wins and the other thread must get an {@link IllegalStateException}.</li>
 * </ul>
 */
class PlatformConcurrencyTest {

    private static final Path GAME_DIR = Path.of(System.getProperty("java.io.tmpdir"), "nekojs-test-gamedir");
    private static final Field PLATFORM_INSTANCE = field(Platform.class, "INSTANCE");
    private static final Field NEKOJS_PATHS_INSTANCE = field(NekoJSPaths.class, "INSTANCE");
    private static final Field NEKO_ID_COMPAT_ADAPTER = field(NekoIdCompat.class, "ADAPTER");

    private Object previousPlatform;
    private Object previousPaths;
    private Object previousIdAdapter;

    private static Field field(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @BeforeAll
    static void initPlatform() {
        TestPlatformInit.ensureInitialized();
    }

    @BeforeEach
    void saveState() throws Exception {
        previousPlatform = PLATFORM_INSTANCE.get(null);
        previousPaths = NEKOJS_PATHS_INSTANCE.get(null);
        previousIdAdapter = NEKO_ID_COMPAT_ADAPTER.get(null);
    }

    @AfterEach
    void restoreState() throws Exception {
        NEKO_ID_COMPAT_ADAPTER.set(null, previousIdAdapter);
        NEKOJS_PATHS_INSTANCE.set(null, previousPaths);
        PLATFORM_INSTANCE.set(null, previousPlatform);
    }

    @Test
    void nekoJSPathsGetInitializesSingletonExactlyOnceAcrossThreads() throws Exception {
        CountingPlatform countingPlatform = new CountingPlatform(new TestPlatformInit.TestIPlatform(GAME_DIR));
        PLATFORM_INSTANCE.set(null, countingPlatform);
        NEKOJS_PATHS_INSTANCE.set(null, null);

        int rounds = 5;
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                NEKOJS_PATHS_INSTANCE.set(null, null);
                countingPlatform.gameDirCalls.set(0);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<NekoJSPaths>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    futures.add(pool.submit(() -> {
                        start.await();
                        return NekoJSPaths.get();
                    }));
                }
                start.countDown();

                Set<NekoJSPaths> results = ConcurrentHashMap.newKeySet();
                for (Future<NekoJSPaths> future : futures) {
                    results.add(future.get(30, TimeUnit.SECONDS));
                }

                assertEquals(1, results.size(),
                        "round " + round + ": all threads must observe the identical NekoJSPaths instance");
                assertNotNull(results.iterator().next());
                assertEquals(1, countingPlatform.gameDirCalls.get(),
                        "round " + round + ": singleton initializer must run exactly once");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentPlatformInitAllowsExactlyOneWinner() throws Exception {
        int rounds = 200;
        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                PLATFORM_INSTANCE.set(null, null);
                CyclicBarrier barrier = new CyclicBarrier(threads);
                List<Future<Boolean>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    futures.add(pool.submit(() -> {
                        barrier.await();
                        try {
                            Platform.init(new TestPlatformInit.TestIPlatform(GAME_DIR));
                            return true;
                        } catch (IllegalStateException expected) {
                            return false;
                        }
                    }));
                }
                int winners = 0;
                for (Future<Boolean> future : futures) {
                    winners += future.get(30, TimeUnit.SECONDS) ? 1 : 0;
                }
                assertEquals(1, winners,
                        "round " + round + ": exactly one concurrent Platform.init call may win");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void platformInitCalledTwiceThrowsIllegalStateException() throws Exception {
        PLATFORM_INSTANCE.set(null, null);
        Platform.init(new TestPlatformInit.TestIPlatform(GAME_DIR));
        assertThrows(IllegalStateException.class,
                () -> Platform.init(new TestPlatformInit.TestIPlatform(GAME_DIR)));
    }

    @Test
    void platformStaticForwardersDelegateAllIPlatformMethods() throws Exception {
        Path packRoot = GAME_DIR.resolve("packs/demo");
        URI planUri = URI.create("file:///demo/mixin-plan.json");
        NbtBinaryCodec codec = NbtBinaryCodec.unsupported();
        RegistryQueryService queryService = new RegistryQueryService() {
            @Override public boolean hasRegistry(String registryId) { return "minecraft:item".equals(registryId); }
            @Override public List<String> all(String registryId) { return List.of("minecraft:stone"); }
            @Override public boolean has(String registryId, String id) { return "minecraft:stone".equals(id); }
            @Override public List<String> tag(String registryId, String tagId) { return List.of(); }
        };

        IPlatform custom = new IPlatform() {
            @Override public boolean isClient() { return false; }
            @Override public boolean isDevelopment() { return true; }
            @Override public boolean isMixinJsEnabled() { return true; }
            @Override public String getMcVersion() { return "26.1.2"; }
            @Override public Path getGameDir() { return GAME_DIR; }
            @Override public Map<String, IModInfo> getMods() { return Map.of(); }
            @Override public Map<String, Path> loadedPackRoots() { return Map.of("demo", packRoot); }
            @Override public void visitLoadedMixinPlans(BiConsumer<String, URI> visitor) { visitor.accept("demo", planUri); }
            @Override public IModInfo getInfo(String modID) { return null; }
            @Override public NbtBinaryCodec nbtBinaryCodec() { return codec; }
            @Override public RegistryQueryService registryQueryService() { return queryService; }
            @Override public String getLoaderId() { return "test"; }
            @Override public String getLoaderVersion() { return "1.0.0"; }
        };

        PLATFORM_INSTANCE.set(null, null);
        Platform.init(custom);

        assertTrue(Platform.isMixinJsEnabled());
        assertEquals(Map.of("demo", packRoot), Platform.loadedPackRoots());

        Map<String, Path> visitedPacks = new LinkedHashMap<>();
        Platform.visitLoadedPackRoots(visitedPacks::put);
        assertEquals(Map.of("demo", packRoot), visitedPacks);

        Map<String, URI> visitedPlans = new LinkedHashMap<>();
        Platform.visitLoadedMixinPlans(visitedPlans::put);
        assertEquals(Map.of("demo", planUri), visitedPlans);

        assertSame(codec, Platform.nbtBinaryCodec());
        assertSame(queryService, Platform.registryQueryService());

        assertEquals("net.minecraft.world.item.crafting", Platform.recipeFieldKindPackage(RecipeFieldKind.INGREDIENT));
        assertEquals("net.minecraft.world.item", Platform.recipeFieldKindPackage(RecipeFieldKind.ITEM_STACK));
        assertNull(Platform.recipeFieldKindPackage(RecipeFieldKind.FLUID_STACK),
                "IPlatform default must not hardcode NeoForge fluid packages");
        assertNull(Platform.recipeFieldKindPackage(RecipeFieldKind.FLUID_INGREDIENT),
                "IPlatform default must not hardcode NeoForge fluid packages");
        assertNull(Platform.recipeFieldKindPackage(RecipeFieldKind.SIZED_FLUID_INGREDIENT),
                "IPlatform default must not hardcode NeoForge fluid packages");
        assertNull(Platform.recipeFieldKindPackage(null));
    }

    @Test
    void concurrentNekoIdCompatInitAllowsExactlyOneWinner() throws Exception {
        int rounds = 200;
        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                NEKO_ID_COMPAT_ADAPTER.set(null, null);
                CyclicBarrier barrier = new CyclicBarrier(threads);
                List<Future<Boolean>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    futures.add(pool.submit(() -> {
                        barrier.await();
                        try {
                            NekoIdCompat.init(id -> id.namespace() + ":" + id.path());
                            return true;
                        } catch (IllegalStateException expected) {
                            return false;
                        }
                    }));
                }
                int winners = 0;
                for (Future<Boolean> future : futures) {
                    winners += future.get(30, TimeUnit.SECONDS) ? 1 : 0;
                }
                assertEquals(1, winners,
                        "round " + round + ": exactly one concurrent NekoIdCompat.init call may win");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void nekoIdCompatRejectsUninitializedNullAndDoubleInit() throws Exception {
        NEKO_ID_COMPAT_ADAPTER.set(null, null);
        assertThrows(IllegalStateException.class, NekoIdCompat::platformIdType);
        assertThrows(NullPointerException.class, () -> NekoIdCompat.init(null));

        NekoIdCompat.init(id -> id.namespace() + ":" + id.path());
        assertEquals(Object.class, NekoIdCompat.platformIdType());
        assertThrows(IllegalStateException.class, () -> NekoIdCompat.init(id -> id.namespace() + ":" + id.path()));
    }

    /** Wraps an IPlatform and counts getGameDir calls, so a test can see whether NekoJSPaths initializes once. */
    private static final class CountingPlatform implements IPlatform {
        private final IPlatform delegate;
        private final AtomicInteger gameDirCalls = new AtomicInteger();

        CountingPlatform(IPlatform delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean isClient() {
            return delegate.isClient();
        }

        @Override
        public boolean isDevelopment() {
            return delegate.isDevelopment();
        }

        @Override
        public String getMcVersion() {
            return delegate.getMcVersion();
        }

        @Override
        public Path getGameDir() {
            gameDirCalls.incrementAndGet();
            return delegate.getGameDir();
        }

        @Override
        public Map<String, IModInfo> getMods() {
            return delegate.getMods();
        }

        @Override
        public IModInfo getInfo(String modID) {
            return delegate.getInfo(modID);
        }

        @Override
        public Set<PlatformCapability> capabilities() {
            return delegate.capabilities();
        }

        @Override
        public String getLoaderId() {
            return delegate.getLoaderId();
        }

        @Override
        public String getLoaderVersion() {
            return delegate.getLoaderVersion();
        }
    }
}
