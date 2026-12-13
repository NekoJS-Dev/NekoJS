package com.tkisor.nekojs.core.villager;

import java.util.Locale;
import java.util.Objects;

/// Declares a trade to append to an existing trade set. The platform adapter updates
/// the live registry only when the candidate generation commits.
public final class VillagerTradeDeclaration {

    private final String tradeSetId;
    private final String wantsId;
    private final int wantsCount;
    private final String additionalWantsId; // nullable
    private final int additionalWantsCount;
    private final String givesId;
    private final int givesCount;
    private final int maxUses;
    private final int xp;
    private final double priceMultiplier;
    private final String scriptId; // nullable, diagnostics only

    public VillagerTradeDeclaration(
            String tradeSetId,
            String wantsId, int wantsCount,
            String additionalWantsId, int additionalWantsCount,
            String givesId, int givesCount,
            int maxUses, int xp, double priceMultiplier,
            String scriptId) {
        this.tradeSetId = requireId(tradeSetId, "trade set");
        this.wantsId = requireId(wantsId, "cost");
        this.wantsCount = requirePositive(wantsCount, "cost count");
        if (additionalWantsId != null) {
            this.additionalWantsId = requireId(additionalWantsId, "secondary cost");
            this.additionalWantsCount = requirePositive(additionalWantsCount, "secondary cost count");
        } else {
            this.additionalWantsId = null;
            this.additionalWantsCount = 0;
        }
        this.givesId = requireId(givesId, "result");
        this.givesCount = requirePositive(givesCount, "result count");
        this.maxUses = requirePositive(maxUses, "maxUses");
        if (xp < 0) {
            throw new IllegalArgumentException("xp must be >= 0 (got " + xp + ")");
        }
        if (!Double.isFinite(priceMultiplier) || priceMultiplier < 0.0D || priceMultiplier > 1.0D) {
            throw new IllegalArgumentException("priceMultiplier must be within 0..1 (got " + priceMultiplier + ")");
        }
        this.xp = xp;
        this.priceMultiplier = priceMultiplier;
        this.scriptId = scriptId;
    }

    public String tradeSetId() {
        return tradeSetId;
    }

    public String wantsId() {
        return wantsId;
    }

    public int wantsCount() {
        return wantsCount;
    }

    /** Secondary cost item id, or {@code null} when the trade has a single cost. */
    public String additionalWantsId() {
        return additionalWantsId;
    }

    public int additionalWantsCount() {
        return additionalWantsCount;
    }

    public String givesId() {
        return givesId;
    }

    public int givesCount() {
        return givesCount;
    }

    public int maxUses() {
        return maxUses;
    }

    public int xp() {
        return xp;
    }

    public double priceMultiplier() {
        return priceMultiplier;
    }

    /** Owning script id for diagnostics, or {@code null} when unavailable. */
    public String scriptId() {
        return scriptId;
    }

    /// Identifies a listing within its trade set. The key excludes the script ID so identical
    /// declarations across scripts and reloads do not append duplicate listings.
    public String listingKey() {
        return "trade[" + wantsId + "x" + wantsCount
                + (additionalWantsId == null ? "" : "+" + additionalWantsId + "x" + additionalWantsCount)
                + "->" + givesId + "x" + givesCount
                + ",maxUses=" + maxUses + ",xp=" + xp + ",price=" + canonicalPrice() + "]";
    }

    /** Canonical identity of the trade-set-scoped declaration ({@link #listingKey()} inside a set). */
    public String key() {
        return tradeSetId + "|" + listingKey();
    }

    /** Stable, locale-independent rendering of the price multiplier ({@code 0.05} stays {@code 0.05}). */
    private String canonicalPrice() {
        String text = String.format(Locale.ROOT, "%.4f", priceMultiplier);
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '0') {
            end--;
        }
        if (end > 0 && text.charAt(end - 1) == '.') {
            end--;
        }
        return text.substring(0, end);
    }

    private static String requireId(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(what + " id must not be empty");
        }
        return value.trim();
    }

    private static int requirePositive(int value, String what) {
        if (value <= 0) {
            throw new IllegalArgumentException(what + " must be > 0 (got " + value + ")");
        }
        return value;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VillagerTradeDeclaration declaration && key().equals(declaration.key());
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(key());
    }

    @Override
    public String toString() {
        return key() + " @ " + tradeSetId + (scriptId == null ? "" : " (from " + scriptId + ")");
    }
}
