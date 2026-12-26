package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.probe.events.ProbeEvents;
import com.tkisor.nekojs.probe.events.ProbeModifyTypeEventJS;
import com.tkisor.nekojs.probe.ir.TypeReflector;
import com.tkisor.nekojs.script.ScriptContextRegistry;
import com.tkisor.nekojs.testfixture.TestPlatformInit;
import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.PolyglotException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class ProbeTypeEditorLifetimeTest {
    public static class Sample {
        public int field;
        public int compute() { return field; }
        public java.io.File file() { return null; }
    }

    @BeforeAll
    static void initialize() {
        TestPlatformInit.ensureInitialized();
    }

    @Test
    void savedGuestEditorsCannotChangeDeclarationsAfterDispatch() {
        var declaration = new TypeReflector().reflect(Sample.class);
        try (var js = Context.newBuilder("js").allowAllAccess(true).build()) {
            ScriptContextRegistry.bind(js, ScriptType.SERVER);
            try {
                js.getBindings("js").putMember("sample", declaration.fqn);
                ProbeEvents.MODIFY_TYPE.execute(js.eval("js", """
                        event => {
                            const editor = event.forClass(sample);
                            editor.setDoc('during dispatch').renameMethod('compute', 'count');
                            globalThis.saved = editor;
                            globalThis.lookup = () => event.forClass(sample);
                        }
                        """));
                var warnings = new ArrayList<String>();
                ProbeIrBuilder.collectOverrides(Map.of(declaration.fqn, declaration), warnings);
                assertTrue(warnings.isEmpty(), warnings.toString());
                for (String expression : List.of("saved.setDoc('late')", "saved.hideField('field')",
                        "saved.addMethod('late', 'boolean')", "saved.renameMethod('compute', 'late')",
                        "saved.hasMethod('compute')", "saved.hasField('field')", "lookup()")) {
                    var failure = assertThrows(PolyglotException.class, () -> js.eval("js", expression), expression);
                    assertTrue(failure.getMessage().contains("[NEKO-4069]"), failure.getMessage());
                }
                assertEquals(List.of("during dispatch"), declaration.docs);
                assertEquals("count", declaration.methods.stream().filter(m -> m.name.equals("compute"))
                        .findFirst().orElseThrow().renameTo);
                assertFalse(declaration.methods.stream().anyMatch(m -> m.name.equals("late")));
                assertFalse(declaration.fields.stream().anyMatch(f -> f.hidden));
            } finally {
                ProbeEvents.MODIFY_TYPE.clearTokens(ScriptType.SERVER);
                ScriptContextRegistry.unbind(js);
            }
        }
    }

    @Test
    void otherRetainedEventsCannotChangeCapturedOverrides() {
        var declaration = new TypeReflector().reflect(Sample.class);
        try (var js = Context.newBuilder("js").allowAllAccess(true).build()) {
            ScriptContextRegistry.bind(js, ScriptType.SERVER);
            try {
                ProbeEvents.ASSIGN_TYPE.execute(js.eval("js", """
                        event => {
                            event.assign('java.io.File', 'string');
                            globalThis.reassign = () => event.assign('java.io.File', 'boolean');
                        }
                        """));
                ProbeEvents.ADD_GLOBAL.execute(js.eval("js", """
                        event => {
                            event.add('First', 'string');
                            globalThis.addGlobal = () => event.add('Late', 'boolean');
                        }
                        """));
                ProbeEvents.SNIPPETS.execute(js.eval("js", """
                        event => {
                            event.add('First', 'first', 'first()');
                            globalThis.addSnippet = () => event.add('Late', 'late', 'late()');
                        }
                        """));
                var overrides = ProbeIrBuilder.collectOverrides(Map.of(declaration.fqn, declaration), new ArrayList<>());
                js.eval("js", "reassign(); addGlobal(); addSnippet();");
                assertEquals("string", declaration.methods.stream().filter(m -> m.name.equals("file"))
                        .findFirst().orElseThrow().returnType.ref.name());
                assertEquals(List.of("First"), overrides.globals().stream().map(g -> g.name()).toList());
                assertEquals(List.of("First"), overrides.snippets().stream().map(s -> s.name()).toList());
            } finally {
                ProbeEvents.ASSIGN_TYPE.clearTokens(ScriptType.SERVER);
                ProbeEvents.ADD_GLOBAL.clearTokens(ScriptType.SERVER);
                ProbeEvents.SNIPPETS.clearTokens(ScriptType.SERVER);
                ScriptContextRegistry.unbind(js);
            }
        }
    }

    @Test
    void editorsRejectOtherThreadsEvenWhileTheirOwnerIsDispatching() {
        var declaration = new TypeReflector().reflect(Sample.class);
        var rejected = new AtomicReference<Throwable>();
        var token = ProbeEvents.MODIFY_TYPE.bus().listen((Consumer<ProbeModifyTypeEventJS>) event -> {
            var editor = event.forClass(declaration.fqn);
            try {
                CompletableFuture.runAsync(editor::hide, Thread::startVirtualThread).join();
            } catch (CompletionException failure) {
                rejected.set(failure.getCause());
            }
            editor.setDoc("owner");
        });
        try {
            ProbeIrBuilder.collectOverrides(Map.of(declaration.fqn, declaration), new ArrayList<>());
            var failure = assertInstanceOf(IllegalStateException.class, rejected.get());
            assertTrue(failure.getMessage().contains("[NEKO-4069]"));
            assertFalse(declaration.hidden);
            assertEquals(List.of("owner"), declaration.docs);
        } finally {
            ProbeEvents.MODIFY_TYPE.bus().unregister(token);
        }
    }
}
