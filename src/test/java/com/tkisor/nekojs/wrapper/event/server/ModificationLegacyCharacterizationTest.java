package com.tkisor.nekojs.wrapper.event.server;

import com.tkisor.nekojs.core.modification.ModificationApplier;
import com.tkisor.nekojs.core.modification.ModificationCandidatePlan;
import com.tkisor.nekojs.core.modification.ModificationDeclaration;
import graal.graalvm.polyglot.Context;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.tkisor.nekojs.testfixture.VanillaRegistryProbe;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A later declaration for the same target replaces the entire earlier declaration,
/// not just overlapping properties. Removing a declaration restores the baseline.
/// Tests with vanilla registries check live item components; the plan and property
/// tests run without registries.
class ModificationLegacyCharacterizationTest {

    private ModificationDomainOwner owner;

    private void requireItemsRegistry() {
        Assumptions.assumeTrue(VanillaRegistryProbe.available(),
                "vanilla registries unavailable in this JVM (no FML loader?)");
        owner = new ModificationDomainOwner();
    }

    @AfterEach
    void restoreEverything() {
        if (owner != null) {
            owner.close();
        }
    }

    /** Collects one plan and runs it through the Adapter's preflight and apply. */
    private ModificationCandidatePlan collect(Consumer<ItemModificationEventJS> collector) {
        ModificationCandidatePlan plan = new ModificationCandidatePlan(owner);
        ItemModificationEventJS event = new ItemModificationEventJS(plan);
        collector.accept(event);
        plan.preflight();
        plan.publish();
        return plan;
    }

    @Test
    void sameTargetMultipleDeclarationsLastOneEntirelyReplacesEarlierOnes() {
        requireItemsRegistry();
        collect(event -> {
            event.modify("minecraft:diamond", item -> {
                item.setMaxStackSize(16);
                item.setRarity("epic");
            });
            event.modify("minecraft:diamond", item -> item.setMaxStackSize(32));
        });

        assertEquals(32, Items.DIAMOND.components().getOrDefault(DataComponents.MAX_STACK_SIZE, 1));
        assertTrue(Items.DIAMOND.components().get(DataComponents.RARITY) == null
                        || !"epic".equals(Items.DIAMOND.components().get(DataComponents.RARITY).getSerializedName()),
                "第二声明必须整体替换第一声明：rarity 不得残留 epic（与旧路径可观察结果一致）");
    }

    @Test
    void removedItemDeclarationNowRestoresBaselineInsteadOfStayingStale() {
        requireItemsRegistry();
        collect(event -> event.modify("minecraft:diamond", item -> item.setMaxStackSize(16)));
        assertEquals(16, Items.DIAMOND.components().getOrDefault(DataComponents.MAX_STACK_SIZE, 1));

        collect(event -> {});

        assertEquals(64, Items.DIAMOND.components().getOrDefault(DataComponents.MAX_STACK_SIZE, 1),
                "声明移除后恢复 NekoJS 持有基线（不再静默 stale）");
        assertEquals(ModificationDomainOwner.Outcome.RESTORED, owner.lastDiagnostics().outcome(),
                "诊断区分 restored（不把静默 stale 当成功）");
    }

    /// The plan must pass repeated declarations to the adapter in registration order without merging them.
    @Test
    void sameTargetDeclarationsKeepOrderAndLastOneWholeReplacesEarlierAtPlanLayer() {
        ItemModificationJS first = new ItemModificationJS();
        first.setMaxStackSize(16);
        first.setRarity("epic");
        ItemModificationJS second = new ItemModificationJS();
        second.setMaxStackSize(32);

        RecordingApplier applier = new RecordingApplier(Map.of("maxStackSize", 64, "maxDamage", 0));
        ModificationCandidatePlan plan = new ModificationCandidatePlan(applier);
        plan.add(new ModificationDeclaration("item", "plan:target", first.normalizedProperties(), "a.js"));
        plan.add(new ModificationDeclaration("item", "plan:target", second.normalizedProperties(), "b.js"));

        assertEquals(2, plan.declarations().size(),
                "同目标多声明全部保留（不引入同 key 拒绝，也不在收集期合并）");
        assertEquals(16, plan.declarations().get(0).properties().get("maxStackSize"));
        assertEquals(32, plan.declarations().get(1).properties().get("maxStackSize"));

        plan.preflight();
        plan.publish();

        assertEquals(2, applier.applied.size(), "Adapter 收到全部声明（不提前合并/丢弃）");
        assertEquals(List.of("a.js", "b.js"), applier.appliedScriptIds, "按声明注册序应用");
        assertEquals(32, applier.target.get("maxStackSize"), "后一声明整体替换前一声明");
        assertNull(applier.target.get("rarity"),
                "第一声明的其它属性不得残留（整体替换，不是按属性合并）");
        assertEquals(0, applier.target.get("maxDamage"), "未声明属性保持基线");
    }

    /// Unlike a plain host object, the [ItemModificationJS] proxy routes script property
    /// writes through the same setters as explicit calls.
    @Test
    void hostPropertyWriteLegacyFactAndProxyObjectViewContract() {
        PlainHostView plain = new PlainHostView();
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("plain", plain);
            String outcome = context.eval("js",
                    "(function () {" +
                    "  try { plain.maxStackSize = 16; } catch (e) { return 'threw:' + e.constructor.name; }" +
                    "  try { return 'assigned,read=' + plain.maxStackSize + ',pending=' + plain.getMaxStackSize(); }" +
                    "  catch (e2) { return 'assigned,read-threw:' + e2.constructor.name; }" +
                    "})()").asString();
            assertTrue(outcome.startsWith("threw:") || outcome.startsWith("assigned"),
                    "unexpected probe outcome: " + outcome);
            assertNull(plain.getMaxStackSize(),
                    "旧事实：普通宿主对象的 property 写不得到达 setter（outcome=" + outcome + "）");
        }

        ItemModificationJS view = new ItemModificationJS();
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("item", view);
            context.eval("js", "item.maxStackSize = 16; item.setRarity('epic');");
        }
        assertEquals(16, view.getMaxStackSize().intValue(),
                "视图实现 ProxyObject 后，宿主形态的 property 写必须到达同一 setter");
        assertEquals("epic", view.getRarity());
    }

    /** A stand-in plain host object: private field plus a public setter, no ProxyObject. */
    public static final class PlainHostView {
        private Integer maxStackSize;

        public Integer getMaxStackSize() {
            return maxStackSize;
        }

        public void setMaxStackSize(int maxStackSize) {
            this.maxStackSize = maxStackSize;
        }
    }

    /// Records declaration order and evaluates each declaration against the original baseline.
    private static final class RecordingApplier implements ModificationApplier {
        private final Map<String, Object> baseline;
        private final Map<String, Object> target = new LinkedHashMap<>();
        private final List<ModificationDeclaration> applied = new ArrayList<>();
        private final List<String> appliedScriptIds = new ArrayList<>();

        RecordingApplier(Map<String, Object> baseline) {
            this.baseline = new LinkedHashMap<>(baseline);
        }

        @Override
        public String adapterId() {
            return "plan-layer-test";
        }

        @Override
        public void preflight(List<ModificationDeclaration> declarations) {
            // Plan-layer fixture: it does not resolve targets (registry resolution belongs to the real Adapter)
        }

        @Override
        public void apply(List<ModificationDeclaration> declarations) {
            target.clear();
            target.putAll(baseline);
            for (ModificationDeclaration declaration : declarations) {
                applied.add(declaration);
                appliedScriptIds.add(declaration.scriptId());
                Map<String, Object> evaluated = new LinkedHashMap<>(baseline);
                evaluated.putAll(declaration.properties());
                target.clear();
                target.putAll(evaluated);
            }
        }
    }
}
