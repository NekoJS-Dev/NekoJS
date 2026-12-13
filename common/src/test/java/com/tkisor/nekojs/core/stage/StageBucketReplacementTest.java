package com.tkisor.nekojs.core.stage;

import com.tkisor.nekojs.core.stage.StagePlatformHooks.ReplacementChange;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StageBucketReplacementTest {

    @Test
    void permanentToTemporaryReplacementReportsOneUpdate() {
        StageBucket bucket = new StageBucket();
        bucket.replace(Set.of("trial"), Map.of());

        Map<String, Long> next = Map.of("trial", 200L);
        assertEquals(List.of(new ReplacementChange("trial", true, 200L)),
                bucket.diffReplacement(Set.of(), next));

        bucket.replace(Set.of(), next);
        assertEquals(List.of(), bucket.diffReplacement(Set.of(), next));
        assertEquals(List.of(new ReplacementChange("trial", true, 100L)),
                bucket.diffReplacement(Set.of(), Map.of("trial", 100L)));
    }
}
