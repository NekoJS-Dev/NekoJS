package com.tkisor.nekojs.wrapper.registry;

import com.tkisor.nekojs.wrapper.registry.gen.BlockBuilder;
import com.tkisor.nekojs.wrapper.registry.gen.BuilderSurface;
import graal.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import net.minecraft.resources.Identifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Scripts in a Graal {@link Context} write {@link BlockBuilder} properties through
/// {@link BuilderSurface}. Finite numbers narrow to `float`; `int` requires an integral,
/// in-range value. Rejections use {@link IllegalArgumentException} naming the member.
class BuilderFloatCoercionBoundaryTest {

    private static BlockBuilder blockBuilder(String id) {
        return new BlockBuilder(Identifier.parse(id));
    }

    /** Executes a script against the surface-wrapped builder. */
    private static void evalOn(BlockBuilder builder, String script) {
        try (Context context = Context.newBuilder("js").allowAllAccess(true).build()) {
            context.getBindings("js").putMember("b", BuilderSurface.of(builder));
            context.eval("js", script);
        }
    }

    @Test
    void fractionalFloatPropertyWriteNarrowsInsteadOfThrowingLossyCoercion() {
        BlockBuilder builder = blockBuilder("mymod:float_boundary");
        evalOn(builder, "b.hardness = 0.9; b.resistance = 1.1;");
        assertEquals(0.9f, builder.getHardness(), 0.0f, "hardness 0.9 must narrow to float 0.9");
        assertEquals(1.1f, builder.getResistance(), 0.0f, "resistance 1.1 must narrow to float 1.1");
    }

    @Test
    void explicitSetterFormAcceptsTheSameFractionalFloats() {
        BlockBuilder builder = blockBuilder("mymod:float_boundary_setter");
        evalOn(builder, "b.setHardness(0.9);");
        assertEquals(0.9f, builder.getHardness(), 0.0f, "explicit setter shares the fixed coercion seam");
    }

    @Test
    void integralDoubleStillNarrowsToInt() {
        BlockBuilder builder = blockBuilder("mymod:int_boundary");
        evalOn(builder, "b.lightLevel = 7.0;");
        assertEquals(7, builder.getLightLevel(), "integral doubles keep narrowing to int");
    }

    @Test
    void fractionalIntIsRejectedLegiblyWithMemberContext() {
        BlockBuilder builder = blockBuilder("mymod:int_boundary_bad");
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> evalOn(builder, "b.lightLevel = 2.5;"));
        assertTrue(error.getMessage().contains("lightLevel") && error.getMessage().contains("integer"),
                "fractional int must be rejected legibly with member context: " + error.getMessage());
        assertTrue(!error.getMessage().contains("lossy"),
                "rejection must not be the raw engine lossy-coercion error: " + error.getMessage());
    }

    @Test
    void nonFiniteFloatIsRejectedLegiblyWithMemberContext() {
        BlockBuilder builder = blockBuilder("mymod:float_boundary_bad");
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> evalOn(builder, "b.hardness = NaN;"));
        assertTrue(error.getMessage().contains("hardness") && error.getMessage().contains("finite"),
                "NaN must be rejected legibly with member context: " + error.getMessage());
    }
}
