//? if neoforge {
package com.tkisor.nekojs.command;

//? if >=26.4 {
/*import net.minecraft.commands.arguments.SerializableArgument;
*///?} else {
import net.minecraft.commands.synchronization.ArgumentTypeInfos;
//?}
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Serialization registration for the custom trust address argument: a real client join makes the
 * server build ClientboundCommandsPacket, which resolves each argument through
 * ArgumentTypeInfos.byClass and serializes the info's numeric command_argument_type registry id. A
 * release once shipped AddressArgument without either registration, so RCON dispatch, which never
 * serializes the tree, passed while every real world entry failed with "Unrecognized argument
 * type".
 *
 * <p>Two legs, matching what a bare JVM can see: {@link #addressArgumentIsRecognized()} pins the
 * class-map half by running the exact supplier the register entry uses, and
 * {@link #argumentTypeRegistrationIsWiredInEveryLoaderEntry()} source-traces the wiring the JVM
 * cannot execute: the NeoForge DeferredRegister pair (registry entry plus same-instance class map)
 * and the fabric ArgumentTypeRegistry call in the fabric entrypoint. The client-visible halves
 * (registry id on the wire, client-side deserialization) need a mod runtime and are left to the
 * runServer spot-check and a maintainer re-trial.
 */
class AddressArgumentSerializationRegistrationTest {

    @Test
    void addressArgumentIsRecognized() {
//? if >=26.4 {
        /*assertNotNull(AddressArgument.TYPE,
                "AddressArgument.TYPE must be non-null for minecraft:command_argument_type registration");
        SerializableArgument<?> unwrapped = SerializableArgument.unwrapOrThrow(AddressArgument.address());
        assertNotNull(unwrapped,
                "SerializableArgument.unwrapOrThrow must resolve AddressArgument");
        assertTrue(unwrapped.type() == AddressArgument.TYPE,
                "AddressArgument#type must return the singleton AddressArgument.TYPE registered in COMMAND_ARGUMENT_TYPE");
*///?} else {
        NekoJSArgumentTypes.addressArgumentInfo();

        assertTrue(ArgumentTypeInfos.isClassRecognized(AddressArgument.class),
                "ArgumentTypeInfos.BY_CLASS must contain AddressArgument, or ClientboundCommandsPacket"
                        + ".createEntry throws 'Unrecognized argument type' and blocks world entry");
        // unpack() is the exact frame the regression hit (ArgumentTypeInfos.unpack -> byClass).
        assertNotNull(ArgumentTypeInfos.unpack(AddressArgument.address()),
                "unpack must resolve a wire template for the trust address argument");
//?}
    }

    @Test
    void argumentTypeRegistrationIsWiredInEveryLoaderEntry() throws IOException {
        Path root = repoRoot();

        // NeoForge shared entry: all NeoForge nodes funnel through this constructor.
        String neoforgeEntry = read(root.resolve(
                "src/main/java/com/tkisor/nekojs/NekoJSMod.java"));
        assertTrue(neoforgeEntry.contains("NekoJSArgumentTypes.register(modEventBus);"),
                "NekoJSMod must wire the argument-type registration during mod construction");

        // The registration unit itself: populates minecraft:command_argument_type (and on <26.4
        // also populates ArgumentTypeInfos.BY_CLASS with the same info instance).
        String registration = read(root.resolve(
                "src/main/java/com/tkisor/nekojs/command/NekoJSArgumentTypes.java"));
        assertTrue(registration.contains("BuiltInRegistries.COMMAND_ARGUMENT_TYPE"),
                "the argument type must be registered in minecraft:command_argument_type (numeric wire id)");
        assertTrue(registration.contains("ArgumentTypeInfos.registerByClass(AddressArgument.class,"),
                "the <26.4 info supplier must populate ArgumentTypeInfos.BY_CLASS for AddressArgument");
        assertTrue(registration.contains("NekoJSArgumentTypes::addressArgumentInfo"),
                "the <26.4 register supplier and the class-map call must be the same instance");
        assertTrue(registration.contains("NekoJSArgumentTypes::addressArgumentType")
                        && registration.contains("return AddressArgument.TYPE;"),
                "the >=26.4 registration must register AddressArgument.TYPE in COMMAND_ARGUMENT_TYPE");

        // Fabric entry: delegates to FabricArgumentTypes.register(), whose default implementation
        // uses fabric-command-api (26.1-26.3) and whose 26.4 override registers AddressArgument.TYPE
        // directly in BuiltInRegistries.COMMAND_ARGUMENT_TYPE.
        String fabricEntry = read(root.resolve(
                "src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java"));
        assertTrue(fabricEntry.contains("FabricArgumentTypes.register();"),
                "the fabric entrypoint must wire FabricArgumentTypes.register() for command sync");
        assertFalse(fabricEntry.contains("ArgumentTypeInfos.registerByClass"),
                "fabric must not call NeoForge's ArgumentTypeInfos.registerByClass hook");

        String fabricLegacyRegistration = read(root.resolve(
                "src/fabric/java/com/tkisor/nekojs/fabric/FabricArgumentTypes.java"));
        assertTrue(fabricLegacyRegistration.contains("ArgumentTypeRegistry.registerArgumentType(")
                        && fabricLegacyRegistration.contains("AddressArgument.class"),
                "FabricArgumentTypes (26.1-26.3) must register AddressArgument via ArgumentTypeRegistry");
        assertFalse(fabricLegacyRegistration.contains("ArgumentTypeInfos.registerByClass"),
                "FabricArgumentTypes (26.1-26.3) must use fabric's ArgumentTypeRegistry, not registerByClass");

        String fabric264Registration = read(root.resolve(
                "versions/26.4.0-fabric/src/main/java/com/tkisor/nekojs/fabric/FabricArgumentTypes.java"));
        assertTrue(fabric264Registration.contains("BuiltInRegistries.COMMAND_ARGUMENT_TYPE")
                        && fabric264Registration.contains("AddressArgument.TYPE"),
                "FabricArgumentTypes (26.4) must register AddressArgument.TYPE in BuiltInRegistries.COMMAND_ARGUMENT_TYPE");
    }

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("cannot locate repo root from " + Path.of("").toAbsolutePath());
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
//?}
