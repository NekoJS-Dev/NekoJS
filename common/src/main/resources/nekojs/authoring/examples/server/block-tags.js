import { ServerEvents } from "nekojs:event/versioned";

// This block tag is separate from the item tag with the same name; follow reload with /reload.
ServerEvents.tags("minecraft:block", event => {
    event.add("nekojs_example:stones", "minecraft:stone");
});
