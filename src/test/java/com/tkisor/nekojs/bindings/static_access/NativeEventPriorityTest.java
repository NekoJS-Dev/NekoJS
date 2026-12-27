//? if neoforge {
package com.tkisor.nekojs.bindings.static_access;

import graal.graalvm.polyglot.Value;
import net.neoforged.bus.api.EventPriority;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeEventPriorityTest {
    @Test
    @ResourceLock(Resources.LOCALE)
    void priorityNamesAreIndependentOfTheHostLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals(EventPriority.HIGH, NativeEventsJS.resolvePriority("high"));
            assertEquals(EventPriority.HIGHEST, NativeEventsJS.resolvePriority(Value.asValue("highest")));
            assertEquals(EventPriority.HIGHEST, NativeEventsJS.resolvePriority("HIGHEST"));
            assertEquals(EventPriority.NORMAL, NativeEventsJS.resolvePriority("unknown"));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
//?}
