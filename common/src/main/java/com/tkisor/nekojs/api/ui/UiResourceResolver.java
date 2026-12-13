package com.tkisor.nekojs.api.ui;

/// Resolves UI textures and fonts against the NekoJS disk pack and platform resource manager.
/// Invalid or missing resources produce a diagnostic status rather than an exception.
/// Use the item binding for item-stack icons.
public interface UiResourceResolver {
    /**
     * Resolves a texture id such as {@code mymod:gui/panel} (the {@code .png}
     * suffix is implied when absent).
     *
     * @param id raw resource id from script props
     * @return resolution status, never null
     */
    ResourceStatus resolveTexture(String id);

    /**
     * Resolves a font id such as {@code mymod:custom} to its definition under
     * {@code font/<path>.json}. The optional {@code .json} suffix is accepted.
     * A resolved definition is available for lookup; it does not establish that
     * the platform has successfully decoded or loaded every font provider.
     *
     * @param id raw resource id from script props
     * @return resolution status, never null
     */
    ResourceStatus resolveFont(String id);
}
