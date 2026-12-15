package com.tkisor.nekojs.api.facade;

import com.tkisor.nekojs.api.annotation.ContractReceiver;
import java.util.Iterator;
import java.util.List;

/// Read-only [Iterable] returned by `Registry.get(...)`. Iteration yields namespaced
/// entry IDs rather than native registry objects, as in `for (const id of Registry.get('minecraft:item'))`.
@ContractReceiver
public interface RegistryView extends Iterable<String> {
    /** Whether the registry itself exists. */
    boolean exists();

    /** Ids of all entries in the registry, including the namespace. */
    List<String> all();

    /** Whether the registry contains the given id. */
    boolean has(String id);

    /** Ids of all entries under the given tag. */
    List<String> tag(String tagId);

    /**
     * Ids of all data map types registered for this registry, for example
     * {@code neoforge:furnace_fuels}.
     */
    List<String> dataMapIds();

    /**
     * Reads the data map value of the given entry as a JSON string; returns {@code null} if the entry
     * or the type does not exist.
     */
    String dataMapValue(String dataMapTypeId, String id);

    @Override
    default Iterator<String> iterator() {
        return all().iterator();
    }
}
