//? if neoforge {
package com.tkisor.nekojs.wrapper.fluid;

import com.tkisor.nekojs.api.data.ValueConversionException;
import com.tkisor.nekojs.wrapper.FluidAmounts;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

/// Splits the optional amount prefix without interpreting the remaining selector as an ID.
record FluidInput(String selector, int amount) {
    static FluidInput parse(String value) {
        int x = value.indexOf('x');
        if (!value.startsWith("/") && x > 0 && x + 1 < value.length() && Character.isWhitespace(value.charAt(x + 1))) {
            return new FluidInput(value.substring(x + 1).trim(), amount(value.substring(0, x).trim()));
        }
        return new FluidInput(value, FluidAmounts.BUCKET);
    }

    private static int amount(String raw) {
        try {
            int slash = raw.indexOf('/');
            int divisor = slash < 0 ? 1 : Integer.parseInt(raw.substring(slash + 1));
            String numerator = slash < 0 ? raw : raw.substring(0, slash);
            boolean buckets = numerator.endsWith("b") || numerator.endsWith("B");
            if (buckets) numerator = numerator.substring(0, numerator.length() - 1);
            double amount = Double.parseDouble(numerator) * (buckets ? FluidAmounts.BUCKET : 1) / divisor;
            if (divisor > 0 && Double.isFinite(amount) && amount >= 1 && amount <= Integer.MAX_VALUE) {
                return (int) Math.floor(amount);
            }
        } catch (NumberFormatException malformed) {
            throw invalidAmount(raw, malformed);
        }
        throw invalidAmount(raw, null);
    }

    private static ValueConversionException invalidAmount(String raw, Throwable cause) {
        return new ValueConversionException(FluidIngredient.class, "positive amount in millibuckets", raw,
                "[NEKO-5012] Fluid amounts must be finite and between 1 and 2147483647 mB with a positive divisor.", cause);
    }
}
//?}
