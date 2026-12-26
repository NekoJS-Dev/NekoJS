package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The first binding registered under a name wins. A duplicate returns `false` without replacing it.
class BindingRegistryDuplicateTest {

    @BeforeAll
    static void initPlatform() {
        // Install the platform fixture before exercising the registry.
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void duplicateNameSecondRegistrationRejectedAndFirstWins() {
        var reg = new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER);
        var first = Binding.of("dup", "first");
        var second = Binding.of("dup", 42);

        assertTrue(reg.register(first), "首次注册必须成功");
        assertFalse(reg.register(second), "同名二次注册必须被拒绝（首胜）");

        var view = reg.viewRegistered();
        assertEquals(1, view.size(), "被拒的重复注册不应新增条目");
        assertSame(first, view.get("dup"), "必须保留首个 binding，不得被后者覆盖");
        assertEquals("first", view.get("dup").value());
        assertEquals(String.class, view.get("dup").valueType());
    }

    @Test
    void moduleExportsLeaveTheGlobalNameAvailableAndEnforceTheirOwnOwnerBoundary() {
        var registry = new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER);
        var core = registry.scopedTo("nekojs");
        var plugin = registry.scopedTo("fixture");
        var helper = Binding.of("Item", "module");
        var global = Binding.of("Item", "global");
        assertTrue(core.register(helper, api -> api.versioned()));
        assertTrue(registry.viewRegistered().isEmpty());
        assertTrue(core.register(global));
        assertFalse(plugin.register("Item", "later"));
        assertSame(global, registry.viewRegistered().get("Item"));
        assertTrue(plugin.register(Binding.of("Item", "plugin"), api -> api.versioned()));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> core.register(helper, api -> api.versioned())).getMessage().contains("NEKO-4057"));
        assertEquals(2, registry.moduleBindings().size());
        assertSame(helper, registry.moduleBindings().getFirst().binding());
        assertEquals("fixture", registry.moduleBindings().getLast().owner());
    }

    @Test
    void duplicateTypedBindingAlsoRejectedByName() {
        var reg = new BindingRegistry.BindingRegistryImpl(ScriptType.TEST);
        var first = Binding.of("probe", new Object());
        // TypedBinding carries valueType explicitly, but is still deduplicated by name
        var second = Binding.of("probe", new Object(), Runnable.class);

        assertTrue(reg.register(first));
        assertFalse(reg.register(second), "TypedBinding 同名也必须被拒绝");
        assertEquals(Object.class, reg.viewRegistered().get("probe").valueType(),
                "显式 valueType 的后者不得生效");
    }

    @Test
    void distinctNamesAllRegister() {
        var reg = new BindingRegistry.BindingRegistryImpl(ScriptType.SERVER);

        assertTrue(reg.register(Binding.of("a", 1)), "不同名注册应成功");
        assertTrue(reg.register(Binding.of("b", 2)), "不同名注册应成功");
        assertEquals(2, reg.viewRegistered().size());
    }
}
