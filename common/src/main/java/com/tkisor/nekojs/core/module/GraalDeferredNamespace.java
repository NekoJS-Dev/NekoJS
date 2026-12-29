package com.tkisor.nekojs.core.module;

import com.oracle.js.parser.ir.Module.ImportPhase;
import com.oracle.js.parser.ir.Module.ModuleRequest;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.objects.Undefined;

import java.net.URI;

/// GraalMC exposes deferred namespaces even though its stable parser rejects
/// the syntax. Enter through the active guest realm so eager and deferred imports
/// share a module record. Nested Context.eval would attach an extra rejection
/// handler and report errors already caught by the importing script.
final class GraalDeferredNamespace {
    private GraalDeferredNamespace() {}

    static Object link(URI virtualModule) {
        var realm = JSRealm.get(null);
        var request = ModuleRequest.create(Strings.fromJavaString(virtualModule.toString()), ImportPhase.Defer);
        var record = realm.getModuleLoader().resolveImportedModule(null, request);
        record.loadRequestedModulesSync(realm, Undefined.instance);
        record.link(realm);
        return record.getModuleNamespace(ImportPhase.Defer);
    }
}
