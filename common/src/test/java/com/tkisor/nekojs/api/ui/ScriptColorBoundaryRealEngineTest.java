package com.tkisor.nekojs.api.ui;

import com.tkisor.nekojs.core.NekoSharedHostAccess;
import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.fs.ClassFilter;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Compares GraalJS conversion to a signed `int` with ARGB bit preservation through
/// [Number] and [UiColor#argbBits(Number)] under the script host access policy.
class ScriptColorBoundaryRealEngineTest {

    /** Host probe that takes the color as a raw {@code int} parameter. */
    public static final class IntColorSeamProbe {
        public int color(int color) {
            return color;
        }
    }

    /** Host probe that takes the color as a {@link Number} and normalizes it to ARGB bits. */
    public static final class NumberColorSeamProbe {
        public int color(Number color) {
            return UiColor.argbBits(color);
        }
    }

    private Context newScriptContext(Object probe) {
        NekoSharedHostAccess hostAccess = new NekoSharedHostAccess(List.of());
        ClassFilter classFilter = new ClassFilter(SandboxConfig.defaultConfig());
        Context context = Context.newBuilder("js")
                .allowExperimentalOptions(true)
                .allowHostAccess(hostAccess.get())
                .allowHostClassLookup(classFilter)
                .allowCreateProcess(false)
                .allowValueSharing(true)
                .option("js.foreign-object-prototype", "true")
                .option("js.nashorn-compat", "true")
                .option("js.ecmascript-version", "latest")
                .option("js.strict", "true")
                .build();
        context.getBindings("js").putMember("probe", probe);
        return context;
    }

    /// An `int` parameter clamps an oversized positive ARGB literal to `Integer.MAX_VALUE`.
    @Test
    void intParametersSaturateInsteadOfWrapping() {
        try (Context context = newScriptContext(new IntColorSeamProbe())) {
            assertEquals(2147483647, context.eval("js", "probe.color(0xFFFFFF00)").asInt(),
                    "engine saturates 0xFFFFFF00 on an int parameter");
            assertEquals(2147483647, context.eval("js", "probe.color(4294967040)").asInt(),
                    "engine saturates the same value as a decimal literal");
        }
    }

    @Test
    void uint32LiteralsArriveAsArgbBitsThroughNumberSeam() {
        try (Context context = newScriptContext(new NumberColorSeamProbe())) {
            Value fromHex = context.eval("js", "probe.color(0xFFFFFF00)");
            assertEquals(-256, fromHex.asInt(), "0xFFFFFF00 (yellow) bits");
            Value fromDecimal = context.eval("js", "probe.color(4294967040)");
            assertEquals(-256, fromDecimal.asInt(), "4294967040 (same value, decimal literal) bits");
            Value opaqueWhite = context.eval("js", "probe.color(0xFFFFFFFF)");
            assertEquals(-1, opaqueWhite.asInt(), "0xFFFFFFFF (opaque white) bits");
        }
    }

    /// Signed 32-bit values must retain their original bit patterns.
    @Test
    void int32RangeValuesPassThroughNumberSeamUnchanged() {
        try (Context context = newScriptContext(new NumberColorSeamProbe())) {
            assertEquals(-256, context.eval("js", "probe.color(-256)").asInt(),
                    "negative int32 from script bitwise color math");
            assertEquals(5, context.eval("js", "probe.color(5)").asInt(), "small positive");
            assertEquals(0, context.eval("js", "probe.color(0)").asInt(), "zero");
        }
    }
}
