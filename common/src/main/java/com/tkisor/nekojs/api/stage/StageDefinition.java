package com.tkisor.nekojs.api.stage;

import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.data.NekoId;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/// Immutable definition of customized presentation metadata, default notification channels,
/// temporary duration defaults, and lifecycle callbacks for a stage.
///
/// @param stage           non-blank stage identifier
/// @param displayName     human-readable display title (empty string when unset)
/// @param description     stage description text (empty string when unset)
/// @param icon            optional item or texture resource identifier used as an icon
/// @param temporary       whether this stage defaults to temporary duration semantics
/// @param defaultTicks    default tick duration when `temporary` is true (must be `> 0`)
/// @param showTitle       whether granting/revoking shows a title banner by default
/// @param showChat        whether granting/revoking sends a chat message by default
/// @param showActionBar   whether granting/revoking displays an action-bar message by default
/// @param grantTitle      custom grant title template (empty string when unset)
/// @param revokeMessage   custom revoke message template (empty string when unset)
/// @param whenGranted     optional callback invoked when the stage is granted
/// @param everyTick       optional callback invoked each server tick while the stage is active
/// @param whenExpired     optional callback invoked when a temporary stage expires
/// @param grantSubtitle   custom grant subtitle template (empty string when unset)
/// @param grantChat       custom grant chat message template (empty string when unset)
/// @param grantActionBar  custom grant action-bar message template (empty string when unset)
/// @param revokeTitle     custom revoke title template (empty string when unset)
/// @param revokeSubtitle  custom revoke subtitle template (empty string when unset)
/// @param revokeChat      custom revoke chat message template (empty string when unset)
/// @param revokeActionBar custom revoke action-bar message template (empty string when unset)
/// @param sound           optional notification sound identifier (null restores default behavior)
@Doc("Immutable definition of customized metadata, notifications, and lifecycle callbacks for a stage.")
public record StageDefinition(
        String stage,
        String displayName,
        String description,
        @Nullable NekoId icon,
        boolean temporary,
        long defaultTicks,
        boolean showTitle,
        boolean showChat,
        boolean showActionBar,
        String grantTitle,
        String revokeMessage,
        @Nullable Consumer<StageTickContext> whenGranted,
        @Nullable Consumer<StageTickContext> everyTick,
        @Nullable Consumer<StageTickContext> whenExpired,
        String grantSubtitle,
        String grantChat,
        String grantActionBar,
        String revokeTitle,
        String revokeSubtitle,
        String revokeChat,
        String revokeActionBar,
        @Nullable NekoId sound) {

    /// Validates stage identifier and temporary duration invariants and normalizes nullable text fields.
    public StageDefinition {
        stage = StageEventSupport.requireStage(stage);
        if (temporary && defaultTicks <= 0L) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Temporary stage '" + stage + "' requires defaultTicks > 0, got: " + defaultTicks);
        }
        if (!temporary && defaultTicks != 0L) {
            throw new IllegalArgumentException(
                    "[NEKO-4071] Permanent stage '" + stage + "' requires defaultTicks == 0, got: " + defaultTicks);
        }
        displayName = Objects.requireNonNullElse(displayName, "");
        description = Objects.requireNonNullElse(description, "");
        grantTitle = Objects.requireNonNullElse(grantTitle, "");
        revokeMessage = Objects.requireNonNullElse(revokeMessage, "");
        grantSubtitle = Objects.requireNonNullElse(grantSubtitle, "");
        grantChat = Objects.requireNonNullElse(grantChat, "");
        grantActionBar = Objects.requireNonNullElse(grantActionBar, "");
        revokeTitle = Objects.requireNonNullElse(revokeTitle, "");
        revokeSubtitle = Objects.requireNonNullElse(revokeSubtitle, "");
        revokeChat = Objects.requireNonNullElse(revokeChat, "");
        revokeActionBar = Objects.requireNonNullElse(revokeActionBar, "");
    }
}
