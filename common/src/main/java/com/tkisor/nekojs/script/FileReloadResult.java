package com.tkisor.nekojs.script;

import com.tkisor.nekojs.core.pack.PackScriptView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/// A snapshot of just this file reload, independent of diagnostics left by unrelated scripts.
public record FileReloadResult(List<PackScriptView> entries, Throwable error) {
    public enum Outcome { SUCCESS, PARTIAL, FAILURE }

    public FileReloadResult {
        entries = List.copyOf(entries);
    }

    static FileReloadResult capture(List<ScriptContainer> affected, Map<String, PackScriptView> executed) {
        List<PackScriptView> entries = new ArrayList<>();
        Throwable first = null;
        for (ScriptContainer script : affected) {
            var view = executed.get(script.id.toString());
            if (view != null) entries.add(view);
            if (first == null && script.lastError != null) first = script.lastError;
        }
        return new FileReloadResult(entries, first);
    }

    /// A skipped entry is neither an execution failure nor evidence that a failed batch partly ran.
    public Outcome outcome() {
        if (error == null) return Outcome.SUCCESS;
        return entries.stream().anyMatch(entry -> entry.status() == PackScriptView.Status.EXECUTED)
                ? Outcome.PARTIAL : Outcome.FAILURE;
    }
}
