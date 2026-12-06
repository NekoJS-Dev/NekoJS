import { ServerEvents } from "nekojs:event/versioned";

// Follow server script reload with vanilla /reload to apply tag changes.
ServerEvents.tags("minecraft:item", event => {
    event.add("nekojs_example:stones", "minecraft:stone");
    event.add("nekojs_example:stones", "minecraft:granite");
    event.remove("nekojs_example:stones", "minecraft:granite");
});
