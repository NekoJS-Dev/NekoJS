package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.core.NekoJSBasePluginManager;
import com.tkisor.nekojs.api.data.AttachedData;
import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.script.ScriptTypeEnv;

/// On first access to `host.data`, calls each plugin's [NekoJSPlugin#attachServerData],
/// [NekoJSPlugin#attachLevelData], or [NekoJSPlugin#attachPlayerData] hook.
/// An exception in one plugin does not prevent the others from running.
public final class AttachedDataHooks {
    private AttachedDataHooks() {}

    public static void fireAttachServer(AttachedData<?> data) {
        for (NekoJSPlugin plugin : NekoJSBasePluginManager.getPlugins()) {
            try {
                plugin.attachServerData(data);
            } catch (Exception e) {
                ScriptTypeEnv.logger(ScriptType.SERVER).error("attachServerData hook failed for " + plugin.getClass().getName(), e);
            }
        }
    }

    public static void fireAttachLevel(AttachedData<?> data) {
        for (NekoJSPlugin plugin : NekoJSBasePluginManager.getPlugins()) {
            try {
                plugin.attachLevelData(data);
            } catch (Exception e) {
                ScriptTypeEnv.logger(ScriptType.SERVER).error("attachLevelData hook failed for " + plugin.getClass().getName(), e);
            }
        }
    }

    public static void fireAttachPlayer(AttachedData<?> data) {
        for (NekoJSPlugin plugin : NekoJSBasePluginManager.getPlugins()) {
            try {
                plugin.attachPlayerData(data);
            } catch (Exception e) {
                ScriptTypeEnv.logger(ScriptType.SERVER).error("attachPlayerData hook failed for " + plugin.getClass().getName(), e);
            }
        }
    }
}
