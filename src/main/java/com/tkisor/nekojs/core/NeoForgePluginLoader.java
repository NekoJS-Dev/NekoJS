// TODO(fabric): there is no Fabric implementation yet; remove this whole-file guard once the port is done
//? if neoforge {
package com.tkisor.nekojs.core;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.annotation.RegisterNekoJSPlugin;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.ModFileScanData;
import org.objectweb.asm.Type;

import java.lang.annotation.ElementType;

/**
 * Platform plugin loader. It only discovers classes marked with {@link RegisterNekoJSPlugin};
 * filtering, instantiation and priority ordering are left to
 * {@link NekoJSBasePluginManager#registerClass} in common.
 */
public final class NeoForgePluginLoader {
    private NeoForgePluginLoader() {}

    private static void registerOwnedClass(ModFileScanData scanData, Class<?> plugin) {
        var owners = scanData.getIModInfoData().stream()
                .flatMap(info -> info.getMods().stream())
                .map(info -> info.getModId()).distinct().toList();
        if (owners.size() == 1) {
            NekoJSBasePluginManager.registerClass(owners.getFirst(), plugin);
        } else {
            // Multi-mod jars require an explicit owner for module publications.
            NekoJSBasePluginManager.registerClass(plugin);
        }
    }

    public static void loadAnnotatedPlugins() {
        Type annotationType = Type.getType(RegisterNekoJSPlugin.class);
        ClassLoader loader = NeoForgePluginLoader.class.getClassLoader();
        for (ModFileScanData data : ModList.get().getAllScanData()) {
            for (ModFileScanData.AnnotationData annotation : data.getAnnotations()) {
                if (annotationType.equals(annotation.annotationType())
                        && annotation.targetType() == ElementType.TYPE) {
                    try {
                        Class<?> plugin = Class.forName(annotation.memberName(), false, loader);
                        registerOwnedClass(data, plugin);
                    } catch (Throwable throwable) {
                        NekoJS.LOGGER.error("Failed to load class for notation: {}", annotation.memberName(), throwable);
                    }
                }
            }
        }
        NekoJS.LOGGER.debug("Plugin scan finished");
    }
}
//?}
