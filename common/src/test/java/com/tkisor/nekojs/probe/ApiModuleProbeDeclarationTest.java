package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.ScriptTypePredicate;
import com.tkisor.nekojs.api.catalog.*;
import com.tkisor.nekojs.api.data.BindingExposure;
import com.tkisor.nekojs.api.facade.IdFacade;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.entity.StableEntity;
import com.tkisor.nekojs.api.entity.StableLivingEntity;
import com.tkisor.nekojs.api.entity.StablePlayer;
import com.tkisor.nekojs.api.entity.StableServerPlayer;
import com.tkisor.nekojs.api.event.StablePlayerChatEvent;
import com.tkisor.nekojs.api.event.StableServerTickEvent;
import com.tkisor.nekojs.api.stage.StageHandle;
import com.tkisor.nekojs.core.fs.NekoJSPaths;
import com.tkisor.nekojs.probe.backend.typescript.TypeScriptProbeBackend;
import com.tkisor.nekojs.probe.ir.TypeReflector;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApiModuleProbeDeclarationTest {
    @Test
    void modulesUseThePublicBindingAndPayloadTypesForEsmAndRequire() throws Exception {
        TestPlatformInit.ensureInitialized();
        Path output = Path.of("build/probe-ts-api-modules");
        var binding = new ModuleBindingCatalogEntry("nekojs/api/stable", "nekojs", BindingExposure.Category.STABLE,
                BindingCatalogEntry.of("ID", ScriptType.SERVER, IdFacade.class, false));
        var pluginBinding = new ModuleBindingCatalogEntry("nekojs/plugins/events/api/stable", "events", BindingExposure.Category.STABLE,
                BindingCatalogEntry.of("ID", ScriptType.SERVER, IdFacade.class, false));
        var event = new ModuleEventCatalogEntry("nekojs:event/stable/addon", "addon", BindingExposure.Category.STABLE,
                ScriptType.SERVER, EventCatalogEntry.of("ServerEvents", "tickPre", ScriptTypePredicate.exact(ScriptType.SERVER),
                NekoId.class, null, false, false));
        var tick = new ModuleEventCatalogEntry("nekojs:event/stable", "nekojs", BindingExposure.Category.STABLE,
                ScriptType.SERVER, EventCatalogEntry.of("ServerEvents", "tickPre", ScriptTypePredicate.exact(ScriptType.SERVER),
                StableServerTickEvent.class, null, false, false));
        var chat = new ModuleEventCatalogEntry("nekojs:event/stable", "nekojs", BindingExposure.Category.STABLE,
                ScriptType.SERVER, EventCatalogEntry.of("PlayerEvents", "chat", ScriptTypePredicate.exact(ScriptType.SERVER),
                        StablePlayerChatEvent.class, null, true, false));
        var keyed = new ModuleEventCatalogEntry("nekojs:event/versioned", "nekojs", BindingExposure.Category.VERSION,
                ScriptType.SERVER, EventCatalogEntry.of("TestEvents", "channel", ScriptType.SERVER,
                        NekoId.class, String.class, false, true));
        var indexed = new ModuleEventCatalogEntry("nekojs:event/versioned", "nekojs", BindingExposure.Category.VERSION,
                ScriptType.SERVER, EventCatalogEntry.of("TestEvents", "indexed", ScriptType.SERVER,
                        NekoId.class, int.class, false, true));
        var selected = new ModuleEventCatalogEntry("nekojs:event/versioned", "nekojs", BindingExposure.Category.VERSION,
                ScriptType.SERVER, EventCatalogEntry.of("TestEvents", "selected", ScriptType.SERVER,
                        NekoId.class, int.class, false, true).requiringSelector());
        var snapshot = new NekoScriptCatalogSnapshot(List.of(ScriptType.SERVER), List.of(), List.of(tick.event(), chat.event(),
                EventCatalogEntry.ofScriptEvent("CustomEvents", "changed", ScriptType.SERVER)), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, Map.of(),
                List.of(), List.of(), List.of(binding, pluginBinding), List.of(event, tick, chat, keyed, indexed, selected), List.of());
        var config = new ProbeConfig(true, ".neko_probe", new ProbeConfig.ScanConfig(
                List.of("com.tkisor.nekojs.api"), List.of(), List.of(), List.of(), 1, "SMART"));
        var reflector = new TypeReflector();
        List<Class<?>> types = List.of(IdFacade.class, NekoId.class, StableServerTickEvent.class,
                StablePlayerChatEvent.class, StableEntity.class, StableLivingEntity.class, StablePlayer.class,
                StableServerPlayer.class, StageHandle.class);
        var context = new ProbeContext.Of(snapshot, types, config, NekoJSPaths.fromGameDir(output),
                "typescript", output, types.stream().map(reflector::reflect).toList());
        Map<String, String> files = new TypeScriptProbeBackend().render(context);
        var baseline = ApiModuleBaseline.fromJson(files.get("@special/api-modules.json"));
        assertEquals(8, baseline.exports().size());
        assertTrue(baseline.exports().get("SERVER:nekojs:event/stable:PlayerEvents.chat").facets().stream()
                .anyMatch(facet -> facet.equals("payload.read:player:" + StablePlayer.class.getName())));
        assertTrue(baseline.exports().containsKey("SERVER:nekojs/plugins/events/api/stable:ID"));
        assertFalse(baseline.exports().containsKey("SERVER:nekojs:event/stable:ID"));
        assertTrue(baseline.exports().get("SERVER:nekojs/api/stable:ID").facets().stream()
                .anyMatch(facet -> facet.startsWith("call:resource(")));
        String server = files.get("@side-only/server/bindings/api-modules.d.ts");
        assertTrue(server.contains("export const ID:"), server);
        assertTrue(server.contains("declare module \"nekojs:event/stable/addon\""), server);
        assertTrue(baseline.exports().containsKey("SERVER:nekojs:event/stable:ServerEvents.tickPre"));
        assertTrue(baseline.exports().containsKey("SERVER:nekojs:event/stable/addon:ServerEvents.tickPre"));
        String globals = files.getOrDefault("@side-only/server/events/index.d.ts", "");
        assertFalse(globals.contains("ServerEvents"), globals);
        assertTrue(globals.contains("CustomEvents"), globals);
        assertFalse(files.getOrDefault("@side-only/client/bindings/api-modules.d.ts", "").contains("export const ID:"));
        for (var file : files.entrySet()) {
            Path target = output.resolve(file.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, file.getValue());
        }
        Files.writeString(output.resolve("tsconfig.json"), """
                {"compilerOptions":{"strict":true,"noEmit":true,"skipLibCheck":false,"target":"ES2022","module":"ESNext","moduleResolution":"Bundler","types":[],"baseUrl":".","paths":{"java:*": ["@package/*"]}},"include":["@package/**/*.d.ts","@side-only/server/bindings/index.d.ts","@side-only/server/events/index.d.ts","exercise.ts"]}
                """);
        Files.writeString(output.resolve("exercise.ts"), """
                import { ID } from 'nekojs/api/stable';
                import { ID as PluginID } from 'nekojs/plugins/events/api/stable';
                // @ts-expect-error Official event modules do not aggregate plugin helper Bindings.
                import { ID as EventModuleID } from 'nekojs:event/stable';
                // @ts-expect-error Plugin Binding modules do not aggregate official event groups.
                import { ServerEvents as PluginBindingEvents } from 'nekojs/plugins/events/api/stable';
                import { PlayerEvents, ServerEvents } from 'nekojs:event/stable';
                import { TestEvents } from 'nekojs:event/versioned';
                import type { $StableEntity, $StablePlayer, $StableServerPlayer } from 'java:com/tkisor/nekojs/api/entity';
                import { ServerEvents as AddonEvents } from 'nekojs:event/stable/addon';
                // @ts-expect-error Events are not part of the Binding aggregate.
                import { ServerEvents as OldServerEvents } from 'nekojs/api/stable';
                // @ts-expect-error Plugin events use the reserved plugin event route.
                import { ServerEvents as OldChanges } from 'nekojs/api/stable/addon';
                ServerEvents.tickPre(event => {
                    const tick: number = event.tick;
                    // @ts-expect-error Stable tick snapshots are read-only.
                    event.tick = tick + 1;
                    // @ts-expect-error No native server leaks into stable payloads.
                    event.server;
                });
                ServerEvents.tickPre("HIGH", event => { const n: number = event.tick; });
                ServerEvents.tickPre("  hiGhEsT\\t", event => { const n: number = event.tick; });
                require("nekojs:event/stable").ServerEvents.tickPre("low", event => {
                    // @ts-expect-error Priority overloads retain the stable event type.
                    event.server;
                });
                // @ts-expect-error Only recognized priorities may precede the callback on an unkeyed bus.
                ServerEvents.tickPre("higher", () => {});
                // @ts-expect-error An unkeyed bus cannot receive a separate selector.
                ServerEvents.tickPre("HIGH", "key", () => {});
                TestEvents.channel("HIGH", e => e.asString());
                TestEvents.channel("normal", "HIGH", e => e.asString());
                TestEvents.indexed(e => e.asString());
                TestEvents.indexed(7, e => e.asString());
                TestEvents.indexed("LOWEST", 7, e => e.asString());
                // @ts-expect-error Two arguments always mean a key and a handler, even for HIGH.
                TestEvents.indexed("HIGH", () => {});
                // @ts-expect-error Priorities cannot weaken the selector type.
                TestEvents.indexed("HIGH", "seven", () => {});
                // @ts-expect-error The first of three arguments must be a valid priority.
                TestEvents.channel("unknown", "HIGH", () => {});
                TestEvents.selected(2, e => e.asString());
                TestEvents.selected("LoW", 2, e => e.asString());
                // @ts-expect-error Required selectors cannot be omitted.
                TestEvents.selected(() => {});
                // @ts-expect-error A priority cannot replace the required numeric selector.
                TestEvents.selected("HIGH", () => {});
                CustomEvents.changed("HIGH", value => { void value; });
                CustomEvents.changed.post("sample");
                // @ts-expect-error Script-created events use the same priority names.
                CustomEvents.changed("urgent", () => {});
                PlayerEvents.chat(event => {
                    // @ts-expect-error The player role is nullable.
                    const required: $StablePlayer = event.player;
                    if (!event.player) return;
                    const entity: $StableEntity = event.player;
                    const name: string = entity.name;
                    const health: number = event.player.health;
                    const server: $StableServerPlayer | null = entity.asServerPlayer();
                    const latency: number | undefined = server?.latency;
                    // @ts-expect-error A base player does not declare server-only members.
                    event.player.latency;
                    // @ts-expect-error Native members are absent from stable entity views.
                    event.player.connection;
                    // @ts-expect-error The Bean property is read-only.
                    event.player = null;
                    void required; void name; void health; void latency;
                });
                // @ts-expect-error No unaudited native event is in the stable group.
                ServerEvents.starting(() => {});
                requiredTick();
                function requiredTick() { require("nekojs:event/stable").ServerEvents.tickPre(e => { const n: number = e.tick; void n; }); }
                const id = ID.resource('minecraft:stone');
                const text: string = ID.asString(id);
                const pluginText: string = PluginID.asString(PluginID.of("stone"));
                const pluginRequired = require("nekojs/plugins/events/api/stable");
                const requiredPluginText: string = pluginRequired.ID.asString(pluginRequired.ID.of("stone"));
                // @ts-expect-error Known plugin require results retain their helper types.
                pluginRequired.ID.absent();
                // @ts-expect-error Official event routes do not alias the owner named events.
                require("nekojs:event/stable").ID;
                // @ts-expect-error Plugin Binding aggregates do not export event groups.
                pluginRequired.ServerEvents;
                const required = require('nekojs/api/stable');
                const same: string = required.ID.asString(required.ID.of('stone'));
                AddonEvents.tickPre(event => {
                    const value: string = event.asString();
                    // @ts-expect-error Owner collisions do not substitute the official tick payload.
                    event.tick;
                    void value;
                });
                // @ts-expect-error The known CommonJS module is not any.
                required.ID.absent();
                // @ts-expect-error Unknown require results must be narrowed.
                require('unknown-module').absent();
                // @ts-expect-error Resource ID input is a string.
                ID.resource(4);
                // @ts-expect-error A module-only export does not create a global.
                globalThis.AddonEvents.tickPre(() => {});
                // @ts-expect-error Native event groups are not globals.
                globalThis.ServerEvents.tickPre(() => {});
                // @ts-expect-error CommonJS Binding aggregates do not expose event groups.
                require("nekojs/api/stable").ServerEvents;
                void text; void same; void pluginText; void requiredPluginText;
                """);
    }
}
