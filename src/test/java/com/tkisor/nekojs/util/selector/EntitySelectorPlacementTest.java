package com.tkisor.nekojs.util.selector;

import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EntitySelectorPlacementTest {

    @Test
    void unconfiguredSelectorsKeepAllPlayersUntilLimited() {
        var selectors = new EntitySelectorsJS();
        var defaults = selectors.builder().create();
        assertFalse(defaults.includesEntities());
        assertFalse(defaults.isWorldLimited());
        assertEquals(Integer.MAX_VALUE, defaults.getMaxResults());
        assertEquals(Integer.MAX_VALUE, selectors.create(b -> b.distanceBelow(13)).getMaxResults());
        assertEquals(1, selectors.builder().limit(1).create().getMaxResults());
        assertEquals(2, selectors.create(b -> b.limit(2)).getMaxResults());
        assertThrows(IllegalArgumentException.class, () -> selectors.builder().limit(0));
    }

    @Test
    void builderChangesDoNotMoveExistingSelectors() throws ReflectiveOperationException {
        Vec3 anchor = new Vec3(4, 5, 6);
        EntitySelectorBuilderJS builder = EntitySelectorBuilderJS.allEntities();
        EntitySelector unchanged = builder.create();
        EntitySelector first = builder.x(10).create();
        EntitySelector second = builder.x(100).y(70).create();

        assertSame(anchor, anchoredPosition(unchanged, anchor));
        assertEquals(new Vec3(10, 5, 6), anchoredPosition(first, anchor));
        assertEquals(new Vec3(100, 70, 6), anchoredPosition(second, anchor));
        assertEquals(new Vec3(10, -2, 9), anchoredPosition(first, new Vec3(-1, -2, 9)));
    }

    @SuppressWarnings("unchecked")
    private static Vec3 anchoredPosition(EntitySelector selector, Vec3 anchor)
            throws ReflectiveOperationException {
        Field position = EntitySelector.class.getDeclaredField("position");
        position.setAccessible(true);
        return ((Function<Vec3, Vec3>) position.get(selector)).apply(anchor);
    }
}
