package com.tkisor.nekojs.wrapper.registry.gen;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
//? if >=26 {
import java.util.Optional;
//?}

/// Builds a sound event with an optional fixed audible range in blocks.
///
/// ```js
/// event.soundEvent('mymod:boom', b => { b.fixedRange = 16 });
/// ```
public final class SoundEventBuilder extends RegistryObjectBuilder<SoundEvent> {

    private Float fixedRange;

    public SoundEventBuilder(Identifier id) {
        super(id);
    }

    /// Returns the fixed range in blocks, or `null` for variable range.
    public Float getFixedRange() {
        return fixedRange;
    }

    public void setFixedRange(Float fixedRange) {
        if (fixedRange != null && fixedRange <= 0) {
            throw new IllegalArgumentException("fixedRange must be > 0 but got " + fixedRange);
        }
        this.fixedRange = fixedRange;
    }

    @Override
    public SoundEvent build() {
//? if >=26 {
        return new SoundEvent(id, Optional.ofNullable(fixedRange));
//?} else {
        /*return fixedRange == null
                ? SoundEvent.createVariableRangeEvent(id)
                : SoundEvent.createFixedRangeEvent(id, fixedRange);
*///?}
    }
}
