import { $VillagerTradeDeclarationEvent, $VillagerTradeReloadEvent } from "java:com/tkisor/nekojs/api/villager";
import { $BlockEntityTickEvent, $RandomTickEvent } from "java:com/tkisor/nekojs/event/level";
import { $DataGeneratorJS } from "java:com/tkisor/nekojs/wrapper";
import { $BlockBrokenEventJS } from "java:com/tkisor/nekojs/wrapper/event/block";
import { $InventoryChangedEventJS } from "java:com/tkisor/nekojs/wrapper/event/player";
import { $BlockModificationEventJS, $ItemModificationEventJS, $LootTableEventJS, $RecipeEventJS, $TagEventJS } from "java:com/tkisor/nekojs/wrapper/event/server";
import { $String } from "java:java/lang";
import { $ResourceLocation } from "java:net/minecraft/resources";
import { $EntityType } from "java:net/minecraft/world/entity";
import { $Item } from "java:net/minecraft/world/item";
import { $Block } from "java:net/minecraft/world/level/block";
import { $BlockEntityType } from "java:net/minecraft/world/level/block/entity";
import { $CommandEvent, $LootTableLoadEvent, $OnDatapackSyncEvent, $RegisterCommandsEvent, $ServerChatEvent, $TagsUpdatedEvent } from "java:net/neoforged/neoforge/event";
import { $EntityJoinLevelEvent, $EntityLeaveLevelEvent } from "java:net/neoforged/neoforge/event/entity";
import { $ItemTossEvent } from "java:net/neoforged/neoforge/event/entity/item";
import { $FinalizeSpawnEvent, $LivingDamageEvent$Post, $LivingDamageEvent$Pre, $LivingDeathEvent, $LivingDropsEvent, $LivingEntityUseItemEvent$Finish, $LivingEntityUseItemEvent$Start, $LivingEntityUseItemEvent$Stop, $LivingEntityUseItemEvent$Tick } from "java:net/neoforged/neoforge/event/entity/living";
import { $AdvancementEvent$AdvancementEarnEvent, $ItemEntityPickupEvent$Post, $ItemEntityPickupEvent$Pre, $PlayerContainerEvent$Close, $PlayerContainerEvent$Open, $PlayerDestroyItemEvent, $PlayerEvent$Clone, $PlayerEvent$ItemCraftedEvent, $PlayerEvent$ItemSmeltedEvent, $PlayerEvent$PlayerChangedDimensionEvent, $PlayerEvent$PlayerLoggedInEvent, $PlayerEvent$PlayerLoggedOutEvent, $PlayerEvent$PlayerRespawnEvent, $PlayerInteractEvent$EntityInteract, $PlayerInteractEvent$LeftClickBlock, $PlayerInteractEvent$RightClickBlock, $PlayerInteractEvent$RightClickItem } from "java:net/neoforged/neoforge/event/entity/player";
import { $BlockEvent$BlockToolModificationEvent, $BlockEvent$EntityMultiPlaceEvent, $BlockEvent$EntityPlaceEvent, $BlockEvent$FarmlandTrampleEvent, $BlockEvent$FluidPlaceBlockEvent, $BlockEvent$NeighborNotifyEvent, $BlockEvent$PortalSpawnEvent, $ExplosionEvent$Detonate, $ExplosionEvent$Start, $LevelEvent$Load, $LevelEvent$Save, $LevelEvent$Unload } from "java:net/neoforged/neoforge/event/level";
import { $ServerAboutToStartEvent, $ServerStartedEvent, $ServerStartingEvent, $ServerStoppedEvent, $ServerStoppingEvent } from "java:net/neoforged/neoforge/event/server";
import { $EntityTickEvent$Post, $EntityTickEvent$Pre, $LevelTickEvent$Post, $LevelTickEvent$Pre, $PlayerTickEvent$Post, $PlayerTickEvent$Pre, $ServerTickEvent$Post, $ServerTickEvent$Pre } from "java:net/neoforged/neoforge/event/tick";

type $NekoPriorityName = "HIGHEST" | "HIGH" | "NORMAL" | "LOW" | "LOWEST";
type $NekoPrioritySpace = " " | "\t" | "\n" | "\r" | "\f" | "\v";
type $NekoPriorityTrim<P extends string> =
    P extends `${$NekoPrioritySpace}${infer Rest}` ? $NekoPriorityTrim<Rest> :
    P extends `${infer Rest}${$NekoPrioritySpace}` ? $NekoPriorityTrim<Rest> : P;
type $NekoEventPriority<P extends string> =
    $NekoPriorityName | (P & (Uppercase<$NekoPriorityTrim<P>> extends $NekoPriorityName ? unknown : never));

declare module "@side-only/server/events" {
}

export {};

declare global {
    namespace BlockEvents {
        function broken(handler: ((event: $BlockBrokenEventJS) => void)): void;
        function broken<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockBrokenEventJS) => void)
        ): void;
        function broken(extra: $Block, handler: ((event: $BlockBrokenEventJS) => void)): void;
        function modification<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $BlockModificationEventJS) => void)
        ): void;
        function modification(handler: ((event: $BlockModificationEventJS) => void)): void;
        function entityPlaced(handler: ((event: $BlockEvent$EntityPlaceEvent) => void)): void;
        function entityPlaced<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$EntityPlaceEvent) => void)
        ): void;
        function entityPlaced(extra: $Block, handler: ((event: $BlockEvent$EntityPlaceEvent) => void)): void;
        function entityMultiPlaced(handler: ((event: $BlockEvent$EntityMultiPlaceEvent) => void)): void;
        function entityMultiPlaced<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$EntityMultiPlaceEvent) => void)
        ): void;
        function entityMultiPlaced(extra: $Block, handler: ((event: $BlockEvent$EntityMultiPlaceEvent) => void)): void;
        function neighborNotify(handler: ((event: $BlockEvent$NeighborNotifyEvent) => void)): void;
        function neighborNotify<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$NeighborNotifyEvent) => void)
        ): void;
        function neighborNotify(extra: $Block, handler: ((event: $BlockEvent$NeighborNotifyEvent) => void)): void;
        function fluidPlaced(handler: ((event: $BlockEvent$FluidPlaceBlockEvent) => void)): void;
        function fluidPlaced<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$FluidPlaceBlockEvent) => void)
        ): void;
        function fluidPlaced(extra: $Block, handler: ((event: $BlockEvent$FluidPlaceBlockEvent) => void)): void;
        function farmlandTrample(handler: ((event: $BlockEvent$FarmlandTrampleEvent) => void)): void;
        function farmlandTrample<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$FarmlandTrampleEvent) => void)
        ): void;
        function farmlandTrample(extra: $Block, handler: ((event: $BlockEvent$FarmlandTrampleEvent) => void)): void;
        function portalSpawn(handler: ((event: $BlockEvent$PortalSpawnEvent) => void)): void;
        function portalSpawn<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$PortalSpawnEvent) => void)
        ): void;
        function portalSpawn(extra: $Block, handler: ((event: $BlockEvent$PortalSpawnEvent) => void)): void;
        function toolModification(handler: ((event: $BlockEvent$BlockToolModificationEvent) => void)): void;
        function toolModification<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$BlockToolModificationEvent) => void)
        ): void;
        function toolModification(
            extra: $Block,
            handler: ((event: $BlockEvent$BlockToolModificationEvent) => void)
        ): void;
        function rightClicked(handler: ((event: $PlayerInteractEvent$RightClickBlock) => void)): void;
        function rightClicked<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $PlayerInteractEvent$RightClickBlock) => void)
        ): void;
        function rightClicked(extra: $Block, handler: ((event: $PlayerInteractEvent$RightClickBlock) => void)): void;
        function placed(handler: ((event: $BlockEvent$EntityPlaceEvent) => void)): void;
        function placed<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $BlockEvent$EntityPlaceEvent) => void)
        ): void;
        function placed(extra: $Block, handler: ((event: $BlockEvent$EntityPlaceEvent) => void)): void;
        function leftClicked(handler: ((event: $PlayerInteractEvent$LeftClickBlock) => void)): void;
        function leftClicked<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $PlayerInteractEvent$LeftClickBlock) => void)
        ): void;
        function leftClicked(extra: $Block, handler: ((event: $PlayerInteractEvent$LeftClickBlock) => void)): void;
        function randomTick(handler: ((event: $RandomTickEvent) => void)): void;
        function randomTick<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Block,
            handler: ((event: $RandomTickEvent) => void)
        ): void;
        function randomTick(extra: $Block, handler: ((event: $RandomTickEvent) => void)): void;
        function blockEntityTick(handler: ((event: $BlockEntityTickEvent) => void)): void;
        function blockEntityTick<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $BlockEntityType<any>,
            handler: ((event: $BlockEntityTickEvent) => void)
        ): void;
        function blockEntityTick(extra: $BlockEntityType<any>, handler: ((event: $BlockEntityTickEvent) => void)): void;
    }

    namespace CommandEvents {
        function register<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $RegisterCommandsEvent) => void)
        ): void;
        function register(handler: ((event: $RegisterCommandsEvent) => void)): void;
        function command<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $CommandEvent) => void)
        ): void;
        function command(handler: ((event: $CommandEvent) => void)): void;
    }

    namespace EntityEvents {
        function damagePre(handler: ((event: $LivingDamageEvent$Pre) => void)): void;
        function damagePre<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $LivingDamageEvent$Pre) => void)
        ): void;
        function damagePre(extra: $EntityType<any>, handler: ((event: $LivingDamageEvent$Pre) => void)): void;
        function damagePost(handler: ((event: $LivingDamageEvent$Post) => void)): void;
        function damagePost<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $LivingDamageEvent$Post) => void)
        ): void;
        function damagePost(extra: $EntityType<any>, handler: ((event: $LivingDamageEvent$Post) => void)): void;
        function death(handler: ((event: $LivingDeathEvent) => void)): void;
        function death<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $LivingDeathEvent) => void)
        ): void;
        function death(extra: $EntityType<any>, handler: ((event: $LivingDeathEvent) => void)): void;
        function drops(handler: ((event: $LivingDropsEvent) => void)): void;
        function drops<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $LivingDropsEvent) => void)
        ): void;
        function drops(extra: $EntityType<any>, handler: ((event: $LivingDropsEvent) => void)): void;
        function finalizeSpawn(handler: ((event: $FinalizeSpawnEvent) => void)): void;
        function finalizeSpawn<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $FinalizeSpawnEvent) => void)
        ): void;
        function finalizeSpawn(extra: $EntityType<any>, handler: ((event: $FinalizeSpawnEvent) => void)): void;
        function tickPre(handler: ((event: $EntityTickEvent$Pre) => void)): void;
        function tickPre<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $EntityTickEvent$Pre) => void)
        ): void;
        function tickPre(extra: $EntityType<any>, handler: ((event: $EntityTickEvent$Pre) => void)): void;
        function tickPost(handler: ((event: $EntityTickEvent$Post) => void)): void;
        function tickPost<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $EntityTickEvent$Post) => void)
        ): void;
        function tickPost(extra: $EntityType<any>, handler: ((event: $EntityTickEvent$Post) => void)): void;
        function joinLevel(handler: ((event: $EntityJoinLevelEvent) => void)): void;
        function joinLevel<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $EntityJoinLevelEvent) => void)
        ): void;
        function joinLevel(extra: $EntityType<any>, handler: ((event: $EntityJoinLevelEvent) => void)): void;
        function leaveLevel(handler: ((event: $EntityLeaveLevelEvent) => void)): void;
        function leaveLevel<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $EntityType<any>,
            handler: ((event: $EntityLeaveLevelEvent) => void)
        ): void;
        function leaveLevel(extra: $EntityType<any>, handler: ((event: $EntityLeaveLevelEvent) => void)): void;
        function useItemStarted(handler: ((event: $LivingEntityUseItemEvent$Start) => void)): void;
        function useItemStarted<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $LivingEntityUseItemEvent$Start) => void)
        ): void;
        function useItemStarted(extra: $Item, handler: ((event: $LivingEntityUseItemEvent$Start) => void)): void;
        function useItemStopped(handler: ((event: $LivingEntityUseItemEvent$Stop) => void)): void;
        function useItemStopped<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $LivingEntityUseItemEvent$Stop) => void)
        ): void;
        function useItemStopped(extra: $Item, handler: ((event: $LivingEntityUseItemEvent$Stop) => void)): void;
        function useItemFinished(handler: ((event: $LivingEntityUseItemEvent$Finish) => void)): void;
        function useItemFinished<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $LivingEntityUseItemEvent$Finish) => void)
        ): void;
        function useItemFinished(extra: $Item, handler: ((event: $LivingEntityUseItemEvent$Finish) => void)): void;
        function useItemTick(handler: ((event: $LivingEntityUseItemEvent$Tick) => void)): void;
        function useItemTick<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $LivingEntityUseItemEvent$Tick) => void)
        ): void;
        function useItemTick(extra: $Item, handler: ((event: $LivingEntityUseItemEvent$Tick) => void)): void;
    }

    namespace ItemEvents {
        function rightClicked(handler: ((event: $PlayerInteractEvent$RightClickItem) => void)): void;
        function rightClicked<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $PlayerInteractEvent$RightClickItem) => void)
        ): void;
        function rightClicked(extra: $Item, handler: ((event: $PlayerInteractEvent$RightClickItem) => void)): void;
        function modification<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ItemModificationEventJS) => void)
        ): void;
        function modification(handler: ((event: $ItemModificationEventJS) => void)): void;
        function canPickUp(handler: ((event: $ItemEntityPickupEvent$Pre) => void)): void;
        function canPickUp<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $ItemEntityPickupEvent$Pre) => void)
        ): void;
        function canPickUp(extra: $Item, handler: ((event: $ItemEntityPickupEvent$Pre) => void)): void;
        function pickedUpPre(handler: ((event: $ItemEntityPickupEvent$Pre) => void)): void;
        function pickedUpPre<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $ItemEntityPickupEvent$Pre) => void)
        ): void;
        function pickedUpPre(extra: $Item, handler: ((event: $ItemEntityPickupEvent$Pre) => void)): void;
        function pickedUp(handler: ((event: $ItemEntityPickupEvent$Post) => void)): void;
        function pickedUp<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $ItemEntityPickupEvent$Post) => void)
        ): void;
        function pickedUp(extra: $Item, handler: ((event: $ItemEntityPickupEvent$Post) => void)): void;
        function dropped(handler: ((event: $ItemTossEvent) => void)): void;
        function dropped<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $ItemTossEvent) => void)
        ): void;
        function dropped(extra: $Item, handler: ((event: $ItemTossEvent) => void)): void;
        function entityInteracted(handler: ((event: $PlayerInteractEvent$EntityInteract) => void)): void;
        function entityInteracted<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $PlayerInteractEvent$EntityInteract) => void)
        ): void;
        function entityInteracted(extra: $Item, handler: ((event: $PlayerInteractEvent$EntityInteract) => void)): void;
        function foodEaten(handler: ((event: $LivingEntityUseItemEvent$Finish) => void)): void;
        function foodEaten<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $LivingEntityUseItemEvent$Finish) => void)
        ): void;
        function foodEaten(extra: $Item, handler: ((event: $LivingEntityUseItemEvent$Finish) => void)): void;
    }

    namespace LevelEvents {
        function loaded<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LevelEvent$Load) => void)
        ): void;
        function loaded(handler: ((event: $LevelEvent$Load) => void)): void;
        function unloaded<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LevelEvent$Unload) => void)
        ): void;
        function unloaded(handler: ((event: $LevelEvent$Unload) => void)): void;
        function saved<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LevelEvent$Save) => void)
        ): void;
        function saved(handler: ((event: $LevelEvent$Save) => void)): void;
        function tickPre<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LevelTickEvent$Pre) => void)
        ): void;
        function tickPre(handler: ((event: $LevelTickEvent$Pre) => void)): void;
        function tickPost<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LevelTickEvent$Post) => void)
        ): void;
        function tickPost(handler: ((event: $LevelTickEvent$Post) => void)): void;
        function tick<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LevelTickEvent$Post) => void)
        ): void;
        function tick(handler: ((event: $LevelTickEvent$Post) => void)): void;
        function explosionStart<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ExplosionEvent$Start) => void)
        ): void;
        function explosionStart(handler: ((event: $ExplosionEvent$Start) => void)): void;
        function beforeExplosion<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ExplosionEvent$Start) => void)
        ): void;
        function beforeExplosion(handler: ((event: $ExplosionEvent$Start) => void)): void;
        function explosionDetonate<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ExplosionEvent$Detonate) => void)
        ): void;
        function explosionDetonate(handler: ((event: $ExplosionEvent$Detonate) => void)): void;
        function afterExplosion<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ExplosionEvent$Detonate) => void)
        ): void;
        function afterExplosion(handler: ((event: $ExplosionEvent$Detonate) => void)): void;
    }

    namespace PlayerEvents {
        function loggedIn<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerEvent$PlayerLoggedInEvent) => void)
        ): void;
        function loggedIn(handler: ((event: $PlayerEvent$PlayerLoggedInEvent) => void)): void;
        function loggedOut<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerEvent$PlayerLoggedOutEvent) => void)
        ): void;
        function loggedOut(handler: ((event: $PlayerEvent$PlayerLoggedOutEvent) => void)): void;
        function chat<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerChatEvent) => void)
        ): void;
        function chat(handler: ((event: $ServerChatEvent) => void)): void;
        function tickPost<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerTickEvent$Post) => void)
        ): void;
        function tickPost(handler: ((event: $PlayerTickEvent$Post) => void)): void;
        function tickPre<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerTickEvent$Pre) => void)
        ): void;
        function tickPre(handler: ((event: $PlayerTickEvent$Pre) => void)): void;
        function cloned<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerEvent$Clone) => void)
        ): void;
        function cloned(handler: ((event: $PlayerEvent$Clone) => void)): void;
        function respawned<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerEvent$PlayerRespawnEvent) => void)
        ): void;
        function respawned(handler: ((event: $PlayerEvent$PlayerRespawnEvent) => void)): void;
        function changedDimension<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerEvent$PlayerChangedDimensionEvent) => void)
        ): void;
        function changedDimension(handler: ((event: $PlayerEvent$PlayerChangedDimensionEvent) => void)): void;
        function advancement<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $AdvancementEvent$AdvancementEarnEvent) => void)
        ): void;
        function advancement(handler: ((event: $AdvancementEvent$AdvancementEarnEvent) => void)): void;
        function containerOpened<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerContainerEvent$Open) => void)
        ): void;
        function containerOpened(handler: ((event: $PlayerContainerEvent$Open) => void)): void;
        function inventoryOpened<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerContainerEvent$Open) => void)
        ): void;
        function inventoryOpened(handler: ((event: $PlayerContainerEvent$Open) => void)): void;
        function containerClosed<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerContainerEvent$Close) => void)
        ): void;
        function containerClosed(handler: ((event: $PlayerContainerEvent$Close) => void)): void;
        function inventoryClosed<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerContainerEvent$Close) => void)
        ): void;
        function inventoryClosed(handler: ((event: $PlayerContainerEvent$Close) => void)): void;
        function entityInteract<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $PlayerInteractEvent$EntityInteract) => void)
        ): void;
        function entityInteract(handler: ((event: $PlayerInteractEvent$EntityInteract) => void)): void;
        function crafted(handler: ((event: $PlayerEvent$ItemCraftedEvent) => void)): void;
        function crafted<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $PlayerEvent$ItemCraftedEvent) => void)
        ): void;
        function crafted(extra: $Item, handler: ((event: $PlayerEvent$ItemCraftedEvent) => void)): void;
        function smelted(handler: ((event: $PlayerEvent$ItemSmeltedEvent) => void)): void;
        function smelted<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $PlayerEvent$ItemSmeltedEvent) => void)
        ): void;
        function smelted(extra: $Item, handler: ((event: $PlayerEvent$ItemSmeltedEvent) => void)): void;
        function destroyed(handler: ((event: $PlayerDestroyItemEvent) => void)): void;
        function destroyed<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $PlayerDestroyItemEvent) => void)
        ): void;
        function destroyed(extra: $Item, handler: ((event: $PlayerDestroyItemEvent) => void)): void;
        function inventoryChanged(handler: ((event: $InventoryChangedEventJS) => void)): void;
        function inventoryChanged<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $Item,
            handler: ((event: $InventoryChangedEventJS) => void)
        ): void;
        function inventoryChanged(extra: $Item, handler: ((event: $InventoryChangedEventJS) => void)): void;
    }

    namespace ServerEvents {
        function tickPre<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerTickEvent$Pre) => void)
        ): void;
        function tickPre(handler: ((event: $ServerTickEvent$Pre) => void)): void;
        function tickPost<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerTickEvent$Post) => void)
        ): void;
        function tickPost(handler: ((event: $ServerTickEvent$Post) => void)): void;
        function recipes<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $RecipeEventJS) => void)
        ): void;
        function recipes(handler: ((event: $RecipeEventJS) => void)): void;
        function afterRecipes<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $RecipeEventJS) => void)
        ): void;
        function afterRecipes(handler: ((event: $RecipeEventJS) => void)): void;
        function generateData(handler: ((event: $DataGeneratorJS) => void)): void;
        function generateData<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: string,
            handler: ((event: $DataGeneratorJS) => void)
        ): void;
        function generateData(extra: string, handler: ((event: $DataGeneratorJS) => void)): void;
        function aboutToStart<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerAboutToStartEvent) => void)
        ): void;
        function aboutToStart(handler: ((event: $ServerAboutToStartEvent) => void)): void;
        function starting<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerStartingEvent) => void)
        ): void;
        function starting(handler: ((event: $ServerStartingEvent) => void)): void;
        function started<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerStartedEvent) => void)
        ): void;
        function started(handler: ((event: $ServerStartedEvent) => void)): void;
        function stopping<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerStoppingEvent) => void)
        ): void;
        function stopping(handler: ((event: $ServerStoppingEvent) => void)): void;
        function stopped<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $ServerStoppedEvent) => void)
        ): void;
        function stopped(handler: ((event: $ServerStoppedEvent) => void)): void;
        function datapackSync<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $OnDatapackSyncEvent) => void)
        ): void;
        function datapackSync(handler: ((event: $OnDatapackSyncEvent) => void)): void;
        function tagsUpdated<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $TagsUpdatedEvent) => void)
        ): void;
        function tagsUpdated(handler: ((event: $TagsUpdatedEvent) => void)): void;
        function lootTableLoad<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LootTableLoadEvent) => void)
        ): void;
        function lootTableLoad(handler: ((event: $LootTableLoadEvent) => void)): void;
        function lootTables<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LootTableEventJS) => void)
        ): void;
        function lootTables(handler: ((event: $LootTableEventJS) => void)): void;
        function tags(handler: ((event: $TagEventJS) => void)): void;
        function tags<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: $ResourceLocation,
            handler: ((event: $TagEventJS) => void)
        ): void;
        function tags(extra: $ResourceLocation, handler: ((event: $TagEventJS) => void)): void;
        function tradeDeclaration<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $VillagerTradeDeclarationEvent) => void)
        ): void;
        function tradeDeclaration(handler: ((event: $VillagerTradeDeclarationEvent) => void)): void;
        function tradeReload<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $VillagerTradeReloadEvent) => void)
        ): void;
        function tradeReload(handler: ((event: $VillagerTradeReloadEvent) => void)): void;
    }

}
