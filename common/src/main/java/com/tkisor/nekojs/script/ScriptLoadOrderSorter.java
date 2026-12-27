package com.tkisor.nekojs.script;

import com.tkisor.nekojs.script.prop.ScriptProperty;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.PriorityQueue;

/// Sorts by descending priority, then applies `after` dependencies between runnable
/// scripts of equal priority. A cycle restores the original order for that whole
/// priority group. Package prerequisites take precedence over the resulting file order.
///
/// Paths start at the script type root. Use `./` to resolve from the declaring script's directory.
/// A trailing `/*` matches descendants. The resolver accepts backslashes and the
/// prefixes `nekojs/`, `nekojs:` and `<type>/`. Unknown references are ignored.
final class ScriptLoadOrderSorter {

    private ScriptLoadOrderSorter() {
    }

    /** Diagnostics of one sort pass: whether problems occurred, plus description fragments that can be
     * joined into a log line. */
    static final class Result {
        private final List<String> problems;

        Result(List<String> problems) {
            this.problems = problems;
        }

        boolean hasProblems() {
            return !problems.isEmpty();
        }

        List<String> problems() {
            return List.copyOf(problems);
        }

        String describe() {
            return String.join("；", problems);
        }
    }

    /** One resolved {@code after} reference: {@code key} is a path relative to the script root, and
     * {@code glob} marks a directory wildcard. */
    private record Ref(String key, boolean glob) {

        /** Whether this reference matches any script key in the batch, whatever its priority or whether it
         * runs. */
        boolean known(Map<String, Boolean> knownKeys) {
            if (!glob) {
                return knownKeys.containsKey(key);
            }
            for (String candidate : knownKeys.keySet()) {
                if (matchesKey(candidate)) {
                    return true;
                }
            }
            return false;
        }

        boolean matchesKey(String candidate) {
            if (!glob) {
                return key.equals(candidate);
            }
            return key.isEmpty() || candidate.startsWith(key + "/");
        }
    }

    /// Reorders a batch in place.
    ///
    /// @param scripts mutable list in discovery order
    /// @param shouldRun determines which scripts participate in dependency ordering
    /// @return diagnostics for unresolved references, cycles and package ordering failures
    static Result applyAfterOrder(List<ScriptContainer> scripts, Predicate<ScriptContainer> shouldRun) {
        List<String> problems = new ArrayList<>();

        scripts.sort((s1, s2) -> {
            int p1 = s1.properties.getOrDefault(ScriptProperty.PRIORITY);
            int p2 = s2.properties.getOrDefault(ScriptProperty.PRIORITY);
            return Integer.compare(p2, p1);
        });

        // Distinguish unknown paths from known targets outside the runnable group.
        Map<String, Boolean> knownKeys = new HashMap<>();
        for (ScriptContainer script : scripts) {
            knownKeys.putIfAbsent(keyOf(script), shouldRun.test(script));
        }

        int i = 0;
        while (i < scripts.size()) {
            int priority = scripts.get(i).properties.getOrDefault(ScriptProperty.PRIORITY);
            int end = i + 1;
            while (end < scripts.size() && scripts.get(end).properties.getOrDefault(ScriptProperty.PRIORITY) == priority) {
                end++;
            }
            topoSortGroup(scripts, i, end, shouldRun, knownKeys, problems);
            i = end;
        }

        applyPackageOrder(scripts, shouldRun, problems);
        return new Result(problems);
    }

    /** Package prerequisites override file preferences; unrelated legacy order stays stable. */
    private static void applyPackageOrder(List<ScriptContainer> scripts, Predicate<ScriptContainer> shouldRun,
                                          List<String> problems) {
        if (scripts.stream().allMatch(script -> script.packDependencies.isEmpty())) return;
        Map<String, Integer> outstanding = new HashMap<>();
        boolean[] runnable = new boolean[scripts.size()];
        String[] selectors = new String[scripts.size()];
        for (int index = 0; index < scripts.size(); index++) {
            ScriptContainer script = scripts.get(index);
            runnable[index] = shouldRun.test(script);
            selectors[index] = (script.packId == null || script.packScope == null) ? null : script.packScope.name() + ":" + script.packId;
            if (runnable[index] && selectors[index] != null) outstanding.merge(selectors[index], 1, Integer::sum);
        }
        int[] waiting = new int[scripts.size()];
        Map<String, List<Integer>> consumers = new HashMap<>();
        PriorityQueue<Integer> ready = new PriorityQueue<>();
        for (int index = 0; index < scripts.size(); index++) {
            if (runnable[index]) {
                for (String provider : scripts.get(index).packDependencies) {
                    if (outstanding.getOrDefault(provider, 0) == 0) continue;
                    waiting[index]++;
                    consumers.computeIfAbsent(provider, ignored -> new ArrayList<>()).add(index);
                }
            }
            if (waiting[index] == 0) ready.add(index);
        }
        List<ScriptContainer> ordered = new ArrayList<>();
        boolean[] emitted = new boolean[scripts.size()];
        while (!ready.isEmpty()) {
            int index = ready.remove();
            emitted[index] = true;
            ordered.add(scripts.get(index));
            String provider = selectors[index];
            if (runnable[index] && provider != null && outstanding.merge(provider, -1, Integer::sum) == 0) {
                for (int consumer : consumers.getOrDefault(provider, List.of())) {
                    if (--waiting[consumer] == 0) ready.add(consumer);
                }
            }
        }
        if (ordered.size() != scripts.size()) {
            problems.add("Package dependency order cannot be resolved");
            for (int index = 0; index < scripts.size(); index++) if (!emitted[index]) ordered.add(scripts.get(index));
        }
        scripts.clear();
        scripts.addAll(ordered);
    }

    /** Stable topological sort of the {@code [from, to)} range (one priority), written back in place. */
    private static void topoSortGroup(List<ScriptContainer> scripts, int from, int to,
                                      Predicate<ScriptContainer> shouldRun,
                                      Map<String, Boolean> knownKeys, List<String> problems) {
        int n = to - from;

        // key → index within the group; only scripts that run can be dependency targets.
        Map<String, Integer> indexByKey = new HashMap<>();
        for (int k = from; k < to; k++) {
            ScriptContainer script = scripts.get(k);
            if (shouldRun.test(script)) {
                indexByKey.putIfAbsent(keyOf(script), k - from);
            }
        }

        int[] inDegree = new int[n];
        List<List<Integer>> successors = new ArrayList<>(n);
        for (int k = 0; k < n; k++) {
            successors.add(new ArrayList<>());
        }

        List<String> unresolved = new ArrayList<>();
        for (int k = from; k < to; k++) {
            ScriptContainer declarer = scripts.get(k);
            if (!shouldRun.test(declarer)) {
                continue;
            }
            for (String raw : declarer.properties.getOrDefault(ScriptProperty.AFTER)) {
                Ref ref = resolve(raw, declarer);
                if (ref == null || !ref.known(knownKeys)) {
                    unresolved.add(display(declarer) + " → " + raw.trim());
                    continue;
                }
                // No runnable target in this group (another priority group, a script that does not run, or a
                // self-reference only): allowed, silently ignored.
                if (ref.glob()) {
                    for (Map.Entry<String, Integer> entry : indexByKey.entrySet()) {
                        if (ref.matchesKey(entry.getKey()) && entry.getValue() != k - from) {
                            addEdge(entry.getValue(), k - from, inDegree, successors);
                        }
                    }
                } else {
                    Integer target = indexByKey.get(ref.key());
                    if (target != null && target != k - from) {
                        addEdge(target, k - from, inDegree, successors);
                    }
                }
            }
        }

        if (!unresolved.isEmpty()) {
            problems.add(formatProblems(unresolved.size() + " 个 after 引用无法解析，已忽略", unresolved));
        }

        // Seed the queue in discovery order.
        ArrayDeque<Integer> ready = new ArrayDeque<>();
        for (int k = 0; k < n; k++) {
            if (inDegree[k] == 0) {
                ready.addLast(k);
            }
        }

        List<ScriptContainer> sorted = new ArrayList<>(n);
        while (!ready.isEmpty()) {
            int node = ready.pollFirst();
            sorted.add(scripts.get(from + node));
            for (int succ : successors.get(node)) {
                if (--inDegree[succ] == 0) {
                    ready.addLast(succ);
                }
            }
        }

        if (sorted.size() < n) {
            boolean[] members = cycleMembers(successors, inDegree);
            List<String> cycled = new ArrayList<>();
            List<String> blocked = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                if (inDegree[k] > 0) {
                    (members[k] ? cycled : blocked).add(display(scripts.get(from + k)));
                }
            }
            problems.add(formatProblems(cycled.size() + " 个脚本构成 after 循环依赖，回退到原始顺序", cycled));
            if (!blocked.isEmpty()) {
                problems.add(formatProblems(blocked.size() + " downstream scripts blocked by after cycles", blocked));
            }
            return;
        }

        for (int k = 0; k < n; k++) {
            scripts.set(from + k, sorted.get(k));
        }
    }

    // Kahn's remaining nodes include dependents of cycles. Only non-trivial strongly
    // connected components are cyclic because self-references were ignored above.
    private static boolean[] cycleMembers(List<List<Integer>> successors, int[] inDegree) {
        int n = inDegree.length;
        List<List<Integer>> predecessors = new ArrayList<>(n);
        for (int i = 0; i < n; i++) predecessors.add(new ArrayList<>());
        boolean[] seen = new boolean[n];
        int[] next = new int[n];
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        ArrayDeque<Integer> finished = new ArrayDeque<>();
        for (int root = 0; root < n; root++) {
            if (inDegree[root] == 0 || seen[root]) continue;
            seen[root] = true;
            stack.push(root);
            while (!stack.isEmpty()) {
                int node = stack.peek();
                List<Integer> edges = successors.get(node);
                if (next[node] == edges.size()) {
                    finished.push(stack.pop());
                    continue;
                }
                int child = edges.get(next[node]++);
                predecessors.get(child).add(node);
                if (!seen[child]) {
                    seen[child] = true;
                    stack.push(child);
                }
            }
        }

        boolean[] members = new boolean[n];
        for (int root : finished) {
            if (!seen[root]) continue;
            seen[root] = false;
            stack.push(root);
            while (!stack.isEmpty()) {
                int node = stack.pop();
                if (node != root) members[node] = members[root] = true;
                for (int parent : predecessors.get(node)) {
                    if (!seen[parent]) continue;
                    seen[parent] = false;
                    stack.push(parent);
                }
            }
        }
        return members;
    }

    private static void addEdge(int target, int dependent, int[] inDegree, List<List<Integer>> successors) {
        successors.get(target).add(dependent);
        inDegree[dependent]++;
    }

    /** Resolves one {@code after} reference; returns {@code null} when it cannot be resolved (absolute
     * path, escaping the root, or an invalid path). */
    private static Ref resolve(String raw, ScriptContainer declarer) {
        String r = raw.trim().replace('\\', '/');
        if (r.isEmpty()) {
            return null;
        }
        boolean glob = false;
        if (r.endsWith("/*")) {
            glob = true;
            r = r.substring(0, r.length() - 2);
        }
        boolean relativeToDeclarer = false;
        while (true) {
            if (r.startsWith("./")) {
                relativeToDeclarer = true;
                r = r.substring(2);
            } else if (r.startsWith("nekojs:")) {
                r = r.substring("nekojs:".length());
            } else if (r.startsWith("nekojs/")) {
                r = r.substring("nekojs/".length());
            } else if (r.startsWith(declarer.type.name + "/")) {
                r = r.substring(declarer.type.name.length() + 1);
            } else if (r.startsWith("/")) {
                r = r.substring(1);
            } else {
                break;
            }
        }
        if (relativeToDeclarer) {
            String key = keyOf(declarer);
            int slash = key.lastIndexOf('/');
            r = slash < 0 ? r : key.substring(0, slash + 1) + r;
        }
        Path normalized;
        try {
            normalized = Path.of(r).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
        if (normalized.isAbsolute()) {
            return null;
        }
        String key = normalized.toString().replace('\\', '/');
        if (key.isEmpty() || key.equals("..") || key.startsWith("../")) {
            return null;
        }
        return new Ref(key, glob);
    }

    /// Derive keys from the discovered script ID so packs outside the type root remain addressable.
    private static String keyOf(ScriptContainer script) {
        String path = script.id.path();
        String prefix = script.type.name + "/";
        return path.startsWith(prefix) ? path.substring(prefix.length()) : path;
    }

    private static String display(ScriptContainer script) {
        return script.type.name + "/" + keyOf(script);
    }

    private static String formatProblems(String prefix, List<String> items) {
        int limit = 5;
        String sample = String.join(", ", items.subList(0, Math.min(limit, items.size())));
        if (items.size() > limit) {
            sample += ", …";
        }
        return prefix + "：" + sample;
    }
}
