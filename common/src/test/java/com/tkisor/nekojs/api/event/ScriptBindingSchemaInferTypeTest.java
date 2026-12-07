package com.tkisor.nekojs.api.event;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.core.fs.ScriptPathProvider;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/// Regression test: [ScriptPathProvider#typeOf] must recognize both flat and packed script layouts.
///
/// Pack scripts are not under any type root: GLOBAL uses
/// `<root>/packs/<id>/<type>_scripts/...`, WORLD uses
/// `<world>/nekojs_packs/<id>/<type>_scripts/...`, and SERVER_CACHE uses
/// `.../server_packs/...`. A check that only matches type-root prefixes returns null for these
/// paths; the precheck schema is then empty and member and event callback validation is silently
/// skipped for every pack script.
class ScriptBindingSchemaInferTypeTest {
    @Test
    void flatScriptUnderTypeRootInfersType() {
        assertEquals(ScriptType.SERVER,
                ScriptPathProvider.typeOf(Path.of("any-root", "server_scripts", "a.js").normalize()));
        assertEquals(ScriptType.CLIENT,
                ScriptPathProvider.typeOf(Path.of("any-root", "client_scripts", "sub", "b.js").normalize()));
    }

    @Test
    void globalPackScriptInfersType() {
        Path packScript = Path.of("arbitrary-root", "packs", "mylib", "server_scripts", "init.js");
        assertEquals(ScriptType.SERVER, ScriptPathProvider.typeOf(packScript.normalize()));
    }

    @Test
    void worldPackScriptOutsideNekojsRootInfersType() {
        // A WORLD pack lives in <world>/nekojs_packs/<id>/...: the world directory is arbitrary,
        // so the nekojs root prefix does not apply
        Path worldPack = Path.of("some-world")
                .resolve("nekojs_packs")
                .resolve("wp").resolve("client_scripts").resolve("hud.js");
        assertEquals(ScriptType.CLIENT, ScriptPathProvider.typeOf(worldPack.normalize()));
    }

    @Test
    void unrelatedPathWithoutScriptsSegmentReturnsNull() {
        assertNull(ScriptPathProvider.typeOf(Path.of("some/random/place/file.js").normalize()));
        assertNull(ScriptPathProvider.typeOf(null));
    }

    @Test
    void sharedNodeModulesAndMalformedPackLayoutsAreNotScriptRoots() {
        assertNull(ScriptPathProvider.typeOf(Path.of(
                "root", "node_modules", "foo", "server_scripts", "bar.js").normalize()));
        assertNull(ScriptPathProvider.typeOf(Path.of(
                "root", "packs", "id", "nested", "server_scripts", "bar.js").normalize()));
        assertNull(ScriptPathProvider.typeOf(Path.of(
                "root", "server_packs", "bucket", "id", "nested", "server_scripts", "bar.js").normalize()));
    }

    @Test
    void serverCachePackLayoutInfersType() {
        assertEquals(ScriptType.SERVER, ScriptPathProvider.typeOf(Path.of(
                "root", "server_packs", "bucket", "pack-id", "server_scripts", "entry.js").normalize()));
    }

    @Test
    void textualTrufflePathKeepsTheScriptRootIdentity() {
        assertEquals("server_scripts/context-callback.js", ScriptPathProvider.authoredPathText(
                "truffle:opaque/server_scripts/context-callback.js", Path.of("").getFileSystem()));
    }
}
