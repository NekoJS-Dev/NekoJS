package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/// Checks the core API symbols that [CoreManagedApiBootstrap#buildContractSymbols()] produces by
/// reflection.
class CoreContractReflectionTest {

    private static List<ApiSymbol> buildSymbols() {
        return CoreManagedApiBootstrap.buildContractSymbols();
    }

    private static Set<String> symbolIds() {
        return buildSymbols().stream()
                .map(s -> s.id().value())
                .collect(Collectors.toSet());
    }

    @Test
    void runtimeApiVersionIsPresent() {
        // version comes from api-runtime.properties, not a hardcoded value
        assertNotNull(ApiRuntimeVersionReader.read().apiVersion());
    }

    @Test
    void allFacadeGlobalsPresent() {
        Set<String> ids = symbolIds();
        for (String global : List.of("global:ID", "global:Platform", "global:Text",
                "global:JsonIO", "global:NBT", "global:Registry", "global:Performance")) {
            assertTrue(ids.contains(global), "missing " + global);
        }
    }

    @Test
    void receiverDualOutputProducesDataTypeSymbols() {
        Set<String> ids = symbolIds();
        // A receiver exposes both a facade member and a member on its data type.
        assertTrue(ids.contains("member:NekoId.namespace"), "NekoId.namespace via IdFacade receiver-dual");
        assertTrue(ids.contains("member:NekoId.path"), "NekoId.path via IdFacade receiver-dual");
        assertTrue(ids.contains("member:NekoId.asString"), "NekoId.asString via IdFacade receiver-dual");
        assertTrue(ids.contains("member:JsonValue.toString"), "JsonValue.toString via JsonFacade receiver-dual");
        assertTrue(ids.contains("member:JsonValue.toPrettyString"), "JsonValue.toPrettyString via JsonFacade receiver-dual");
        assertTrue(ids.contains("member:NbtValue.kind"), "NbtValue.kind via NbtFacade receiver-dual");
        assertTrue(ids.contains("member:NbtValue.toSnbt"), "NbtValue.toSnbt via NbtFacade receiver-dual");
        assertTrue(ids.contains("member:TextValue.bold"), "TextValue.bold via TextFacade receiver-dual");
        assertTrue(ids.contains("member:TextValue.color"), "TextValue.color via TextFacade receiver-dual");
        assertTrue(ids.contains("member:TextValue.black"), "TextValue.black via TextFacade receiver-dual");
        assertTrue(ids.contains("member:TextValue.append"), "TextValue.append via TextFacade receiver-dual");
    }

    @Test
    void nbtScalarRemapApplied() {
        Set<String> ids = symbolIds();
        // @Remap maps byteValue→byte and so on (Java keyword conflicts)
        assertTrue(ids.contains("member:NBT.byte"), "NBT.byte via @Remap");
        assertTrue(ids.contains("member:NBT.short"), "NBT.short via @Remap");
        assertTrue(ids.contains("member:NBT.int"), "NBT.int via @Remap");
        assertTrue(ids.contains("member:NBT.long"), "NBT.long via @Remap");
        assertTrue(ids.contains("member:NBT.float"), "NBT.float via @Remap");
        assertTrue(ids.contains("member:NBT.double"), "NBT.double via @Remap");
        assertFalse(ids.contains("member:NBT.byteValue"), "byteValue should be remapped to byte");
    }

    @Test
    void reflectDataTypeCoversOwnMethodsAndRecordAccessors() {
        Set<String> ids = symbolIds();
        assertTrue(ids.contains("member:TextValue.isEmpty"), "TextValue.isEmpty via reflectDataType");
        assertTrue(ids.contains("member:RegistryView.exists"), "RegistryView.exists via reflectDataType");
        assertTrue(ids.contains("member:RegistryView.all"), "RegistryView.all via reflectDataType");
        assertTrue(ids.contains("member:RegistryView.dataMapIds"), "RegistryView.dataMapIds via reflectDataType");
        assertTrue(ids.contains("member:NbtEntry.key"), "NbtEntry.key via reflectDataType (record component)");
        assertTrue(ids.contains("member:NbtEntry.value"), "NbtEntry.value via reflectDataType (record component)");
        assertTrue(ids.contains("member:ModInfo.id"), "ModInfo.id via reflectDataType (contract name override)");
        assertTrue(ids.contains("member:ModInfo.name"), "ModInfo.name via reflectDataType (contract name override)");
        assertTrue(ids.contains("member:ModInfo.version"), "ModInfo.version via reflectDataType (contract name override)");
        assertTrue(ids.contains("member:PerfTimer.mark"), "PerfTimer.mark via reflectDataType (contract name override)");
        assertTrue(ids.contains("member:PerfTimer.end"), "PerfTimer.end via reflectDataType (contract name override)");
        assertTrue(ids.contains("member:PerfTimer.report"), "PerfTimer.report via reflectDataType (contract name override)");
        assertTrue(ids.contains("member:PerfTimer.elapsedMillis"), "PerfTimer.elapsedMillis via reflectDataType (contract name override)");
    }

    @Test
    void nbtCompoundSymbolReflectedAfterFacadeAddition() {
        Set<String> ids = symbolIds();
        assertTrue(ids.contains("member:NBT.compound"), "NBT.compound via NbtFacade reflection");
    }

    @Test
    void scriptEventRegistrationSymbolsReflected() {
        Set<String> ids = symbolIds();
        assertTrue(ids.contains("member:ScriptEventRegistrationEvent.targetType"),
                "ScriptEventRegistrationEvent.targetType via reflectEventRegistrationSymbols");
        assertTrue(ids.contains("member:ScriptEventRegistrationEvent.register"),
                "ScriptEventRegistrationEvent.register via reflectEventRegistrationSymbols");
    }

    @Test
    void contractNameOverridesPropagateToTypeReferences() {
        // Nullable results must reference the script contract name rather than the Java class name.
        ApiSymbol getInfo = findSymbol("member:Platform.getInfo");
        assertNotNull(getInfo);
        ApiTypeRef getInfoReturn = getInfo.signatures().getFirst().returnType();
        assertEquals(ApiTypeRef.Kind.UNION, getInfoReturn.kind());
        assertTrue(containsSymbolRef(getInfoReturn, "type:ModInfo"),
                "Platform.getInfo return UNION must contain type:ModInfo, got " + getInfoReturn.name());

        ApiSymbol start = findSymbol("member:Performance.start");
        assertNotNull(start);
        ApiTypeRef startReturn = start.signatures().getFirst().returnType();
        assertTrue(containsSymbolRef(startReturn, "type:PerfTimer"),
                "Performance.start return must contain type:PerfTimer");
    }

    @Test
    void jsonValueAndNbtValueReturnAsSymbolButParamsAsPrimitive() {
        // JSON results expose methods, while parameters accept plain JSON values.
        ApiSymbol parse = findSymbol("member:JsonIO.parse");
        assertNotNull(parse);
        ApiTypeRef parseReturn = parse.signatures().getFirst().returnType();
        assertTrue(containsSymbolRef(parseReturn, "type:JsonValue"),
                "JsonIO.parse return must contain type:JsonValue");

        ApiSymbol toString = findSymbol("member:JsonIO.toString");
        assertNotNull(toString);
        assertEquals("json", toString.signatures().getFirst().parameters().getFirst().type().name(),
                "JsonIO.toString param must be PRIMITIVE json");
    }

    /** Recursively checks whether an ApiTypeRef (possibly UNION or SYMBOL) contains the given symbol name. */
    private static boolean containsSymbolRef(ApiTypeRef type, String symbolName) {
        if (type.kind() == ApiTypeRef.Kind.SYMBOL && symbolName.equals(type.name())) return true;
        return type.arguments().stream().anyMatch(a -> containsSymbolRef(a, symbolName));
    }

    @Test
    void symbolCountReasonable() {
        int count = buildSymbols().size();
        assertTrue(count >= 110, "reflected symbol count should be >= 110, got " + count);
    }

    private ApiSymbol findSymbol(String id) {
        return buildSymbols().stream()
                .filter(s -> s.id().value().equals(id))
                .findFirst()
                .orElse(null);
    }
}
