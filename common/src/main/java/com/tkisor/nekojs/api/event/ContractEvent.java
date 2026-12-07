package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.surface.ApiTypeRef;

import java.util.List;
import java.util.Objects;

/// An event contract entry describing the reflected or declared metadata of a script event
/// (group, name, script tier, dispatch mode, cancellability, and payload fields).
///
/// @param group event group name (such as `"ServerEvents"`, as passed to `EventGroup.of(...)`)
/// @param name event name (such as `"started"`; scripts call `ServerEvents.started(...)`)
/// @param tier script type tier (`STARTUP`, `SERVER`, or `CLIENT`)
/// @param dispatch dispatch semantics (`PLAIN` for no key, `BY_ID` for string-id dispatch)
/// @param dispatchKeyType key type for `BY_ID` events (always `"string"` on the script side; `null` for `PLAIN`)
/// @param cancellable three-state cancellability: `true`/`false` if known, `null` if unspecified
/// @param payload payload field descriptors (property names visible on the script side; may be empty)
/// @param docs optional documentation string
public record ContractEvent(
        String group,
        String name,
        EventTier tier,
        Dispatch dispatch,
        String dispatchKeyType,
        Boolean cancellable,
        List<ContractEventField> payload,
        String docs
) {
    public ContractEvent {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(dispatch, "dispatch");
        if (dispatch == Dispatch.BY_ID && (dispatchKeyType == null || dispatchKeyType.isBlank())) {
            throw new IllegalArgumentException("BY_ID event requires dispatchKeyType: " + group + "." + name);
        }
        if (dispatch == Dispatch.PLAIN && dispatchKeyType != null) {
            throw new IllegalArgumentException("PLAIN event must not have dispatchKeyType: " + group + "." + name);
        }
        payload = List.copyOf(payload == null ? List.of() : payload);
    }

    /// Script tier of an event.
    public enum EventTier {
        STARTUP, SERVER, CLIENT
    }

    /// Dispatch semantics of an event.
    public enum Dispatch {
        PLAIN, BY_ID
    }

    /// An event payload field descriptor.
    ///
    /// [FieldKind#PORTABLE] means the field carries a cross-platform portable type in [#portType()];
    /// [FieldKind#NATIVE] means the field name is stable while its value is a platform-native object.
    public record ContractEventField(
            String name,
            FieldKind kind,
            ApiTypeRef portType,
            String docs
    ) {
        public ContractEventField {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            if (kind == FieldKind.PORTABLE && portType == null) {
                throw new IllegalArgumentException("PORTABLE field requires portType: " + name);
            }
            if (kind == FieldKind.NATIVE && portType != null) {
                throw new IllegalArgumentException("NATIVE field must not have portType: " + name);
            }
        }
    }

    /// Value classification for a [ContractEventField].
    public enum FieldKind {
        PORTABLE, NATIVE
    }
}
