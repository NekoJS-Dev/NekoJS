package com.tkisor.nekojs.client.posteffect;

import com.tkisor.nekojs.api.ScriptType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostEffectBindingContractTest {

    @Test
    void bindingInheritsCloseInsteadOfOverridingIt() {
        assertThrows(NoSuchMethodException.class,
                () -> PostEffectsJS.class.getDeclaredMethod("close", ScriptType.class),
                "the generation lifecycle owns declaration cleanup");
    }

    @Test
    void bindingActionsAndDeclarationMembersStaySeparate() {
        Set<String> bindingMembers = Arrays.stream(PostEffectsJS.class.getMethods())
                .map(Method::getName).collect(Collectors.toSet());
        assertTrue(bindingMembers.containsAll(Set.of("set", "clear", "toggle", "current", "isActive")),
                "the binding lost caller-visible members: " + bindingMembers);
        for (String name : Set.of("register", "unregister")) {
            assertFalse(bindingMembers.contains(name), "the binding must not expose " + name);
        }
        for (Method method : PostEffectEventJS.class.getMethods()) {
            assertFalse(Set.of("set", "clear", "toggle", "current").contains(method.getName()),
                    "the declaration event must not expose " + method.getName());
        }
    }
}
