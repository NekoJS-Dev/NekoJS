package com.tkisor.nekojs.core;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registration and atomic publication of the sorted view in
 * {@link NekoJSBasePluginManager}.
 *
 * <p>Both {@code registerClass} overloads and {@code getPlugins}/{@code getOwnedPlugins}
 * synchronize on the class lock, so a registration can never be visible while the sorted
 * view still holds the previous snapshot ({@code CopyOnWriteArrayList} is kept).
 */
class NekoJSBasePluginManagerTest {

    private static final List<Class<?>> PLUGIN_CLASSES = List.of(
            PluginP0.class, PluginP1.class, PluginP2.class, PluginP3.class, PluginP4.class,
            PluginP5.class, PluginP6.class, PluginP7.class, PluginP8.class, PluginP9.class);

    private static final Field ENTRIES_FIELD = field("ENTRIES");
    private static final Field SORTED_VIEW_FIELD = field("sortedView");
    private static final Field OWNED_VIEW_FIELD = field("ownedView");

    private Object previousEntries;
    private Object previousSortedView;
    private Object previousOwnedView;

    private static Field field(String name) {
        try {
            Field f = NekoJSBasePluginManager.class.getDeclaredField(name);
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
    void resetStaticState() throws Exception {
        previousEntries = ENTRIES_FIELD.get(null);
        previousSortedView = SORTED_VIEW_FIELD.get(null);
        previousOwnedView = OWNED_VIEW_FIELD.get(null);
        ENTRIES_FIELD.set(null, new CopyOnWriteArrayList<>());
        SORTED_VIEW_FIELD.set(null, null);
        OWNED_VIEW_FIELD.set(null, null);
    }

    @AfterEach
    void restoreStaticState() throws Exception {
        SORTED_VIEW_FIELD.set(null, null);
        OWNED_VIEW_FIELD.set(null, null);
        ENTRIES_FIELD.set(null, previousEntries == null ? new CopyOnWriteArrayList<>() : previousEntries);
    }

    /**
     * Deterministic race test: a reader thread has entered the snapshot computation in
     * getPlugins (it holds the old snapshot and has not written sortedView yet) while
     * another thread finishes registerClass. If registerClass is not held by the class
     * lock, it finishes at once and the reader then writes the old snapshot back to
     * sortedView, so the new plugin is missing from the final view for good.
     */
    @Test
    void getPluginsDoesNotPublishStaleViewWhenRegisterInterleaves() throws Exception {
        // Register one plugin first, so the reader has an old snapshot it can sort.
        NekoJSBasePluginManager.registerClass(PluginP0.class);

        BlockingEntries blockingEntries = new BlockingEntries();
        blockingEntries.addAll((List<?>) ENTRIES_FIELD.get(null));
        ENTRIES_FIELD.set(null, blockingEntries);
        SORTED_VIEW_FIELD.set(null, null);
        OWNED_VIEW_FIELD.set(null, null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<List<NekoJSPlugin>> reader = pool.submit(NekoJSBasePluginManager::getPlugins);
            assertTrue(blockingEntries.entered.await(10, TimeUnit.SECONDS),
                    "reader must enter ENTRIES.stream() before registrar starts");

            Future<?> registrar = pool.submit(() -> {
                NekoJSBasePluginManager.registerClass(PluginP1.class);
                return null;
            });

            // registerClass blocks on the class lock until the reader releases it.
            try {
                registrar.get(500, TimeUnit.MILLISECONDS);
            } catch (TimeoutException expected) {
                // Expected: the registrar waits until the reader releases the class lock.
            }

            blockingEntries.release.countDown();
            assertDoesNotThrow(() -> reader.get(10, TimeUnit.SECONDS));
            assertDoesNotThrow(() -> registrar.get(10, TimeUnit.SECONDS));

            List<NekoJSPlugin> finalView = NekoJSBasePluginManager.getPlugins();
            assertEquals(2, finalView.size(),
                    "final view must contain initial plugin plus concurrently registered plugin");
            assertTrue(finalView.stream().anyMatch(PluginP1.class::isInstance),
                    "final view must not be a stale snapshot missing the concurrently registered plugin");
        } finally {
            blockingEntries.release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentRegisterClassAndGetPluginsNeverThrowsAndFinalViewIsComplete() throws Exception {
        int registrarThreads = 4;
        int getterThreads = 4;
        int rounds = 20;
        // Duplicate discoveries are deduplicated by (identity, class): with concurrent
        //        duplicate registerClass calls, the final view holds each of the 10 unique classes
        //        exactly once (a duplicate classpath entry once listed the common/common-api jar
        //        twice, so the same plugin class was scanned twice and ScriptProperty
        //        registered twice, which crashed).
        int expectedSize = PLUGIN_CLASSES.size();

        ExecutorService pool = Executors.newFixedThreadPool(registrarThreads + getterThreads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch registrarsDone = new CountDownLatch(registrarThreads);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < registrarThreads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int r = 0; r < rounds; r++) {
                        for (Class<?> clazz : PLUGIN_CLASSES) {
                            NekoJSBasePluginManager.registerClass(clazz);
                        }
                    }
                    registrarsDone.countDown();
                    return null;
                }));
            }
            for (int t = 0; t < getterThreads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    while (registrarsDone.getCount() > 0) {
                        NekoJSBasePluginManager.getPlugins();
                        NekoJSBasePluginManager.getOwnedPlugins();
                    }
                    return null;
                }));
            }

            start.countDown();
            for (Future<?> future : futures) {
                assertDoesNotThrow(() -> future.get(60, TimeUnit.SECONDS));
            }

            assertEquals(expectedSize, NekoJSBasePluginManager.getPlugins().size(),
                    "final sorted view must contain every unique plugin class exactly once");
            assertEquals(expectedSize, NekoJSBasePluginManager.getOwnedPlugins().size(),
                    "final owned view must contain every unique plugin class exactly once");
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void duplicateDiscoveryOfSameClassRegistersOnce() {
        NekoJSBasePluginManager.registerClass(PluginP0.class);
        NekoJSBasePluginManager.registerClass(PluginP0.class);

        assertEquals(1, NekoJSBasePluginManager.getPlugins().size(),
                "same class discovered twice (duplicate classpath entry) must register exactly once");
        assertEquals(1, NekoJSBasePluginManager.getOwnedPlugins().size());
    }

    /**
     * Plugins with the same priority must be ordered by class FQN, not by registration
     * order. Registration order comes from the platform's annotation scan (NeoForge's
     * {@code getAllScanData()} is a Set), and binding registration is first-wins, so
     * ordering by registration order lets the effective binding change per JVM run.
     * Seven of the eight built-in plugins share the default priority 1000.
     */
    @Test
    void samePriorityPluginsAreOrderedByClassNameNotRegistrationOrder() {
        NekoJSBasePluginManager.registerClass(SamePriorityB.class);
        NekoJSBasePluginManager.registerClass(SamePriorityC.class);
        NekoJSBasePluginManager.registerClass(SamePriorityA.class);

        List<Class<?>> expected = List.of(SamePriorityA.class, SamePriorityB.class, SamePriorityC.class);
        assertEquals(expected,
                NekoJSBasePluginManager.getPlugins().stream().map(Object::getClass).map(c -> (Class<?>) c).toList());
        assertEquals(expected,
                NekoJSBasePluginManager.getOwnedPlugins().stream()
                        .map(owned -> (Class<?>) owned.plugin().getClass()).toList());
    }

    /** A higher priority still outranks the FQN order. */
    @Test
    void priorityStillOutranksClassName() {
        NekoJSBasePluginManager.registerClass(SamePriorityA.class);
        NekoJSBasePluginManager.registerClass(PluginP9.class);

        assertEquals(List.of(PluginP9.class, SamePriorityA.class),
                NekoJSBasePluginManager.getPlugins().stream().map(p -> (Class<?>) p.getClass()).toList());
    }

    @Test
    void registerPluginPreservesInstanceAndDeduplicatesByIdentity() {
        ParameterizedInstancePlugin instance = new ParameterizedInstancePlugin("entrypoint-state");
        ParameterizedInstancePlugin second = new ParameterizedInstancePlugin("duplicate");

        NekoJSBasePluginManager.registerPlugin("fabric-addon", instance);
        NekoJSBasePluginManager.registerPlugin("fabric-addon", second);

        List<NekoJSPlugin> plugins = NekoJSBasePluginManager.getPlugins();
        assertEquals(1, plugins.size(), "duplicate (owner, class) registration must be skipped");
        assertSame(instance, plugins.getFirst(), "registerPlugin must keep the exact provided instance");
        assertEquals("fabric-addon", NekoJSBasePluginManager.getOwnedPlugins().getFirst().identity().ownerId());
    }

    @Test
    void registerPluginAppliesMetadataFiltersAndRejectsNull() {
        assertThrows(NullPointerException.class,
                () -> NekoJSBasePluginManager.registerPlugin("fabric-addon", null),
                "null plugin instance must fail fast");

        NekoJSBasePluginManager.registerPlugin("fabric-addon", new ClientOnlyInstancePlugin());
        NekoJSBasePluginManager.registerPlugin("fabric-addon", new MissingModInstancePlugin());

        assertTrue(NekoJSBasePluginManager.getPlugins().isEmpty(),
                "clientOnly and missing requiredMods plugins must be filtered out");
    }

    /** A CopyOnWriteArrayList that blocks in stream(): it copies the snapshot
     *  before blocking, which makes the stale-view race reproducible. */
    private static final class BlockingEntries extends CopyOnWriteArrayList<Object> {
        private static final long serialVersionUID = 1L;
        final transient CountDownLatch entered = new CountDownLatch(1);
        final transient CountDownLatch release = new CountDownLatch(1);
        private transient volatile List<Object> snapshot;

        @Override
        public Stream<Object> stream() {
            snapshot = List.copyOf(this);
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return snapshot.stream();
        }
    }

    @RegisterNekoJSPlugin(priority = 1000)
    public static class PluginP0 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1001)
    public static class PluginP1 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1002)
    public static class PluginP2 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1003)
    public static class PluginP3 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1004)
    public static class PluginP4 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1005)
    public static class PluginP5 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1006)
    public static class PluginP6 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1007)
    public static class PluginP7 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1008)
    public static class PluginP8 implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(priority = 1009)
    public static class PluginP9 implements NekoJSPlugin {}

    // Three plugins with the same priority (the default 1000), registered
    // deliberately as B, C, A, which differs from FQN order.
    @RegisterNekoJSPlugin
    public static class SamePriorityA implements NekoJSPlugin {}

    @RegisterNekoJSPlugin
    public static class SamePriorityB implements NekoJSPlugin {}

    @RegisterNekoJSPlugin
    public static class SamePriorityC implements NekoJSPlugin {}

    /// Plugin with no default constructor: reflective instantiation would fail, proving registerPlugin keeps it.
    @RegisterNekoJSPlugin(priority = 1200)
    public static final class ParameterizedInstancePlugin implements NekoJSPlugin {
        final String marker;

        ParameterizedInstancePlugin(String marker) {
            this.marker = marker;
        }
    }

    @RegisterNekoJSPlugin(clientOnly = true)
    public static final class ClientOnlyInstancePlugin implements NekoJSPlugin {}

    @RegisterNekoJSPlugin(requiredMods = "missing_mod_for_test")
    public static final class MissingModInstancePlugin implements NekoJSPlugin {}
}
