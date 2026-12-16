#!/usr/bin/env python3
"""NekoJS build/CI 子集与 processor 延期替代 gate（工单 33 / W9）。

只读 gate：解析节点事实源（settings/stonecutter/versions/*/gradle.properties/CI workflow/
buildSrc convention）、规范 spec 声明、编译产物与声明基线，输出逐项结论与失败诊断。
不新增 Gradle project、不写任何 golden、不修改任何基线。

用法：
  python tools/nekojs-ci-gates.py all [--json]
  python tools/nekojs-ci-gates.py subsets|processor|declaration|nodes
  python tools/nekojs-ci-gates.py source-roots --node <节点>
  python tools/nekojs-ci-gates.py selftest        # 植入故障自检（证明 gate 会红）

失败输出格式（每条都能定位节点、输入、期望与 owner）：
  <check> <subject> node=<node> input=<file> expected=<...> owner=<owner> :: <detail>
"""

import argparse
import contextlib
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

WORKFLOW = ".github/workflows/ci-build.yml"
PLATFORM_GATE_TASK = "platformGateTest"
PROCESSOR_LOADER_OPTION = "-Anekojs.loader"
PROCESSOR_MC_OPTION = "-Anekojs.mc"


# ---------------------------------------------------------------- Gate results

class Gate:
    """一个 check：owner / 输入 / 逐项输出 / 失败诊断（票 33 AC2/AC8）。"""

    def __init__(self, check, owner, inputs):
        self.check = check
        self.owner = owner
        self.inputs = list(inputs)
        self.rows = []
        self.failures = []

    def row(self, subject, state, evidence):
        self.rows.append({"subject": subject, "state": state, "evidence": evidence})
        return state

    def fail(self, subject, node, input_file, expected, detail):
        self.failures.append({
            "check": self.check, "subject": subject, "node": node,
            "input": input_file, "expected": expected, "owner": self.owner, "detail": detail,
        })

    @property
    def state(self):
        return "fail" if self.failures else "pass"

    def report(self):
        return {"check": self.check, "owner": self.owner, "inputs": self.inputs,
                "rows": self.rows, "failures": self.failures, "state": self.state}


# ---------------------------------------------------------------- Configured nodes

NODE_VERSION_RE = re.compile(r'^\s*versions\((?P<plain>[^)]*)\)', re.M)
NODE_FABRIC_RE = re.compile(
    r'^\s*version\("(?P<id>[^"]+)",\s*"(?P<mc>[^"]+)"\)\.buildscript\s*=\s*"(?P<script>[^"]+)"', re.M)


def parse_nodes(repo=REPO):
    """节点图唯一事实源 = settings.gradle.kts 的 stonecutter DSL（票 33 AC4/AC5）。"""
    text = (repo / "settings.gradle.kts").read_text(encoding="utf-8")
    nodes = []
    for m in NODE_VERSION_RE.finditer(text):
        for raw in m.group("plain").split(","):
            node = raw.strip().strip('"')
            if node:
                nodes.append({"id": node, "script": "build.gradle.kts"})
    for m in NODE_FABRIC_RE.finditer(text):
        nodes.append({"id": m.group("id"), "script": m.group("script")})
    for node in nodes:
        props = {}
        prop_file = repo / "versions" / node["id"] / "gradle.properties"
        if prop_file.is_file():
            for line in prop_file.read_text(encoding="utf-8").splitlines():
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k, v = line.split("=", 1)
                    props[k.strip()] = v.strip()
        node["props"] = props
        node["platform"] = props.get("deps.platform", "")
        node["project"] = ":" + node["id"]
    return nodes


# ---------------------------------------------------------------- CI subsets

# Each subset declares its purpose, required checks and intentional exclusions against the node graph.
SUBSET_SPEC = {
    "neoforge-nbt": {
        "purpose": "NeoForge-only portable binary NBT smoke (Fabric conventions do not register nbtSmokeTest)",
        "owner": "neoforge-nbt/CI-build owner",
        "expect": ["1.21.1", "26.1.2", "26.2.0", "26.3.0", "26.4.0"],
        "expectPlatform": "neoforge",
        "skip": ["26.1.2-fabric", "26.2.0-fabric", "26.3.0-fabric", "26.4.0-fabric"],
        "commands": [":${{ matrix.node }}:nbtSmokeTest"],
        "steps": ["Build version nodes"],
        "workflow": ["node: 1.21.1", "node: 26.1.2", "node: 26.2.0", "node: 26.3.0", "node: 26.4.0"],
        "intentionalSkip": [
            "Fabric nodes are excluded from this subset: Fabric conventions do not register nbtSmokeTest "
            "(NBT codecs are provided by NeoForge platform adapters; Fabric uses IPlatform default unsupported semantics)"],
    },
    "fabric-artifact-smoke": {
        "purpose": "Fabric artifact entrypoint/NeoForge leak verification + development runtime smoke",
        "owner": "fabric-artifact/CI-build owner",
        "expect": ["26.1.2-fabric", "26.2.0-fabric", "26.3.0-fabric", "26.4.0-fabric"],
        "expectPlatform": "fabric",
        "skip": ["1.21.1", "26.1.2", "26.2.0", "26.3.0", "26.4.0"],
        "commands": [":${{ matrix.node }}:jar"],
        "steps": ["Build Fabric smoke artifact", "Verify packaged Fabric artifact",
                  "Run Fabric development runtime smoke"],
        "workflow": ["- 26.1.2-fabric", "- 26.2.0-fabric", "- 26.3.0-fabric", "- 26.4.0-fabric",
                     'find "versions/$node/build/libs"'],
        "intentionalSkip": [
            "Each Fabric matrix job builds its own jar without publishing an intermediate "
            "artifact. Gradle checks the local assembly; the smoke job checks its node-local final "
            "jar and development runtime. Uploaded-byte identity is no longer claimed.",
            "NeoForge nodes are excluded from this subset: their artifact surface is covered by release-publish",
        ],
    },
    "all-node-build": {
        "purpose": "All-node build (compileJava -> test -> check, including isolation gates / "
                   "verifyDevModSourceSets / artifact verification)",
        "owner": "build-convention/CI-build owner",
        "expect": ["1.21.1", "26.1.2", "26.2.0", "26.3.0", "26.4.0",
                   "26.1.2-fabric", "26.2.0-fabric", "26.3.0-fabric", "26.4.0-fabric"],
        "expectPlatform": None,
        "skip": [],
        "commands": [":${{ matrix.node }}:build"],
        "steps": ["Build version nodes"],
        "workflow": ["node: 1.21.1", "node: 26.1.2", "node: 26.2.0", "node: 26.3.0", "node: 26.4.0",
                     "node: 26.1.2-fabric", "node: 26.2.0-fabric", "node: 26.3.0-fabric", "node: 26.4.0-fabric"],
        "intentionalSkip": [],
    },
    "release-publish": {
        "purpose": "Publish NeoForge and Fabric jars to GitHub Releases and CurseForge",
        "owner": "release/CI-publish owner",
        "expect": ["1.21.1", "26.1.2", "26.2.0", "26.3.0", "26.4.0",
                   "26.1.2-fabric", "26.2.0-fabric", "26.3.0-fabric", "26.4.0-fabric"],
        "expectPlatform": None,
        "skip": [],
        "commands": [],
        "steps": ["Create GitHub release", "Publish to CurseForge"],
        "workflow": [],
        "intentionalSkip": [],
    },
}


def strip_comments(text):
    """剥掉 // 行注释与 /* */ 块注释（字符串字面量内的 // 保留原样）。

    票 33 review F4：processor gate 的 option 判定必须基于**实际代码**，否则注解里
    写一行 "-Anekojs.platform=nf26" 就能让"已删掉真实传参"的节点假阳通过。
    Kotlin/Java 的字符串字面量里出现 // 是可能的（如 URL），所以按状态机处理。
    """
    out = []
    i = 0
    in_line = in_block = False
    quote = None
    while i < len(text):
        ch = text[i]
        nxt = text[i + 1] if i + 1 < len(text) else ""
        if in_line:
            if ch == "\n":
                in_line = False
                out.append(ch)
            i += 1
            continue
        if in_block:
            if ch == "*" and nxt == "/":
                in_block = False
                i += 2
                continue
            if ch == "\n":
                out.append(ch)
            i += 1
            continue
        if quote is not None:
            out.append(ch)
            if ch == "\\" and nxt:
                out.append(nxt)
                i += 2
                continue
            if ch == quote:
                quote = None
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_block = True
            i += 2
            continue
        if ch in ("\"", "'"):
            quote = ch
            out.append(ch)
            i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def iter_run_commands(text):
    """粗粒度提取 workflow 的 run: 命令块；不引入 PyYAML 依赖。"""
    lines = text.splitlines()
    out, i = [], 0
    while i < len(lines):
        m = re.match(r"^\s*-?\s*run:\s*(\||>)?\s*(.*)$", lines[i])
        if m:
            if m.group(1):
                indent = len(lines[i]) - len(lines[i].lstrip())
                i += 1
                while i < len(lines) and (not lines[i].strip()
                                          or (len(lines[i]) - len(lines[i].lstrip())) > indent):
                    out.append(lines[i])
                    i += 1
                continue
            out.append(m.group(2))
        i += 1
    return "\n".join(out)


def workflow_job(workflow, job):
    match = re.search(r"(?ms)^  " + re.escape(job) + r":\n(.*?)(?=^  [a-zA-Z0-9_-]+:\n|\Z)", workflow)
    return match.group(1) if match else ""


def check_release_steps(gate, workflow, nodes):
    if not re.search(r"(?m)^ +files: +artifacts/\*\.jar *$", workflow_job(workflow, "release")):
        gate.fail("release-publish", "github", WORKFLOW, "files: artifacts/*.jar",
                  "GitHub release must include jars from both loaders")

    # Match the file, loader and game version in the same active CurseForge step.
    uploads = []
    for step in re.split(r"(?m)^      - ", workflow_job(workflow, "curseforge"))[1:]:
        if not re.search(r"(?mi)^ +uses: +Kir-Antipov/mc-publish@", step):
            continue
        inputs = {key: value.strip("'\"") for key, value in re.findall(
            r"(?m)^ +(curseforge-id|files|loaders|game-versions): +([^ #\n]+)", step)}
        if "curseforge-id" in inputs:
            uploads.append(inputs)

    for node in nodes:
        # Fabric's 26.2.0-fabric node builds and publishes for Minecraft 26.2.
        version = node["props"].get("deps.minecraft", "")
        loader = node["platform"]
        pattern = f"artifacts/nekojs-{loader}-{version}-*.jar"
        matches = [(step.get("loaders"), step.get("game-versions"))
                   for step in uploads if step.get("files") == pattern]
        if matches != [(loader, version)]:
            gate.fail("release-publish", node["id"], WORKFLOW,
                      f"one CurseForge upload for {pattern} with loaders={loader} and game-versions={version}",
                      f"Found {len(matches)} matching file steps with metadata {matches}")


def gate_subsets(repo=REPO):
    gate = Gate("ci-subset-consistency", "build-convention/CI-build owner",
                [WORKFLOW, "settings.gradle.kts", "versions/*/gradle.properties"])
    nodes = parse_nodes(repo)
    ids = [n["id"] for n in nodes]
    workflow = (repo / WORKFLOW).read_text(encoding="utf-8")
    commands = iter_run_commands(workflow)

    for name, spec in SUBSET_SPEC.items():
        expected = spec["expect"]
        gate.row(name, "purpose", spec["purpose"])
        for node in expected:
            if node not in ids:
                gate.fail(name, node, "settings.gradle.kts", "node 存在于 stonecutter 节点图",
                          "CI 子集声明覆盖了节点图里不存在的节点")
        for token in spec["commands"]:
            if token not in commands:
                owner_node = next((n for n in expected if n in token), None)
                gate.fail(name, token, WORKFLOW, "run 命令块含 " + token,
                          "子集缺少期望的节点任务（节点 " + str(owner_node) + "）")
        for token in spec["steps"]:
            if token not in workflow:
                gate.fail(name, token, WORKFLOW, "workflow 含步骤 " + token,
                          "子集缺少期望的步骤")
        for token in spec["workflow"]:
            if token not in workflow:
                owner_node = next((n for n in expected if n in token), None)
                gate.fail(name, token, WORKFLOW, "workflow 含 " + token,
                          "子集缺少期望的制品路径（节点 " + str(owner_node) + "）")
        for note in spec["intentionalSkip"]:
            gate.row(name, "intentional-skip", note)
        for node in spec["skip"]:
            if node not in ids:
                gate.fail(name, node, "settings.gradle.kts", "skip 节点存在于节点图",
                          "intentional skip 指向不存在的节点")
                continue
            platform = next(n["platform"] for n in nodes if n["id"] == node)
            if spec["expectPlatform"] and platform == spec["expectPlatform"]:
                gate.fail(name, node, "versions/" + node + "/gradle.properties",
                          "skip 节点平台 != " + spec["expectPlatform"],
                          "skip 与节点平台不符：该节点平台是 " + platform)

    all_covered, all_skipped = set(), set()
    for spec in SUBSET_SPEC.values():
        all_covered |= set(spec["expect"])
        all_skipped |= set(spec["skip"])
    for node in ids:
        if node not in all_covered:
            gate.fail("all-node-coverage", node, "settings.gradle.kts",
                      "节点被至少一个 CI 子集覆盖",
                      "节点既不在任何子集 expect 也未列入 intentional skip")
        else:
            purpose = next(s["purpose"] for s in SUBSET_SPEC.values() if node in s["expect"])
            gate.row(node, "covered", purpose)

    # The all-node build matrix must match the Stonecutter node graph exactly.
    build_nodes_block = workflow_job(workflow, "build-nodes")
    matrix_nodes = set(re.findall(r"^\s*-\s+node:\s*([^\s#]+)", build_nodes_block, flags=re.M))
    for node in ids:
        if node not in matrix_nodes:
            gate.fail("all-node-build", node, WORKFLOW,
                      "build-nodes matrix includes node: " + node,
                      "build-nodes matrix omits a node (source of truth: " + ",".join(ids) + ")")
    if ":${{ matrix.node }}:build" not in commands:
        gate.fail("all-node-build", "matrix-build-cmd", WORKFLOW,
                  "build-nodes run command contains :${{ matrix.node }}:build",
                  "build-nodes job does not run :${{ matrix.node }}:build")
    check_release_steps(gate, workflow, nodes)
    return gate


# ---------------------------------------------------------------- gate: processor wiring

def gate_processor(repo=REPO):
    """SpecCoverageProcessor wiring across NeoForge and Fabric nodes.

    Verifies that SpecCoverageProcessor declares the dimension-based options
    `nekojs.loader` and `nekojs.mc` (with zero hardcoded platform tag list),
    that every version node's build convention wires `:common-api-processor`
    and passes `-Anekojs.loader=<platform>` and `-Anekojs.mc=...`, and that
    every version node defines `deps.minecraft` without obsolete `deps.platform_tag`.
    """
    processor_rel = ("common-api-processor/src/main/java/com/tkisor/nekojs/api/spec/processor/"
                     "SpecCoverageProcessor.java")
    gate = Gate("spec-coverage-processor-wiring", "build-convention owner",
                ["buildSrc/src/main/kotlin/nekojs.neoforge-node.gradle.kts",
                 "buildSrc/src/main/kotlin/nekojs.fabric-node.gradle.kts",
                 "versions/*/gradle.properties", processor_rel])
    nodes = parse_nodes(repo)
    processor_text = strip_comments((repo / processor_rel).read_text(encoding="utf-8"))
    declares_loader = re.search(r'LOADER_OPTION\s*=\s*"nekojs\.loader"', processor_text) is not None
    declares_mc = re.search(r'MC_OPTION\s*=\s*"nekojs\.mc"', processor_text) is not None
    gate.row("processor-options", "declared",
             "loader_option=%s mc_option=%s (source of truth: %s)"
             % (str(declares_loader).lower(), str(declares_mc).lower(), processor_rel))
    if not declares_loader:
        gate.fail("processor-options", None, processor_rel, 'LOADER_OPTION = "nekojs.loader"',
                  'SpecCoverageProcessor does not declare LOADER_OPTION = "nekojs.loader"')
    if not declares_mc:
        gate.fail("processor-options", None, processor_rel, 'MC_OPTION = "nekojs.mc"',
                  'SpecCoverageProcessor does not declare MC_OPTION = "nekojs.mc"')

    for node in nodes:
        platform = node["platform"]
        convention = repo / ("buildSrc/src/main/kotlin/nekojs.%s-node.gradle.kts" % platform)
        raw = convention.read_text(encoding="utf-8") if convention.is_file() else ""
        # Strip comments before matching so a commented-out compiler arg cannot cause a false pass.
        text = strip_comments(raw)
        wired = 'annotationProcessor(project(":common-api-processor"))' in text
        expected_loader_arg = '"%s=%s"' % (PROCESSOR_LOADER_OPTION, platform)
        passes_loader = expected_loader_arg in text
        passes_mc = PROCESSOR_MC_OPTION + "=" in text
        mc_version = node["props"].get("deps.minecraft", "")
        obsolete_tag = node["props"].get("deps.platform_tag")

        gate.row(node["id"], "platform=" + platform,
                 "wired=%s loader_arg=%s mc_arg=%s mc=%s obsolete_platform_tag=%s"
                 % (str(wired).lower(), str(passes_loader).lower(), str(passes_mc).lower(),
                    mc_version or "<missing>", obsolete_tag if obsolete_tag is not None else "none"))

        if not wired:
            gate.fail(node["id"], node["id"], str(convention.relative_to(repo)),
                      "%s convention wires :common-api-processor" % platform,
                      "%s convention does not declare annotationProcessor(project(\":common-api-processor\"))"
                      % platform)
        if not passes_loader:
            gate.fail(node["id"], node["id"], str(convention.relative_to(repo)),
                      "%s convention passes %s=%s" % (platform, PROCESSOR_LOADER_OPTION, platform),
                      "%s convention does not pass %s=%s" % (platform, PROCESSOR_LOADER_OPTION, platform))
        if not passes_mc:
            gate.fail(node["id"], node["id"], str(convention.relative_to(repo)),
                      "%s convention passes %s=..." % (platform, PROCESSOR_MC_OPTION),
                      "%s convention does not pass %s=..." % (platform, PROCESSOR_MC_OPTION))
        if not mc_version:
            gate.fail(node["id"], node["id"], "versions/" + node["id"] + "/gradle.properties",
                      "deps.minecraft is defined",
                      "node %s is missing deps.minecraft" % node["id"])
        if obsolete_tag is not None:
            gate.fail(node["id"], node["id"], "versions/" + node["id"] + "/gradle.properties",
                      "deps.platform_tag is not present",
                      "node %s still defines obsolete deps.platform_tag=%s" % (node["id"], obsolete_tag))
    return gate


# ---------------------------------------------------------------- gate: declaration

def gate_declaration(repo=REPO):
    """declaration 覆盖 gate 的输入/输出登记（票 33 AC2）。

    真正的断言在 Java 侧（ManagedDeclarationCoverageGateTest，输出
    common/build/nekojs-gates/declaration-parity.json）；本 check 把输入、输出与失败
    诊断项登记进同一报告，并核验产物存在（缺失 = not verified）。
    """
    fixture_rel = "common/src/test/resources/nekojs/platform-gates/declaration-parity.txt"
    report_rel = "common/build/nekojs-gates/declaration-parity.json"
    gate = Gate("declaration-parity", "Managed Surface/Probe owner",
                ["common/src/main/java/com/tkisor/nekojs/core/api/CoreManagedApiBootstrap.java",
                 "common/src/main/java/com/tkisor/nekojs/probe/backend/typescript/"
                 "ManagedApiDeclarationGenerator.java",
                 fixture_rel])
    if not (repo / fixture_rel).is_file():
        gate.fail("declaration", None, fixture_rel, "只读基线存在",
                  "缺少 declaration 基线 fixture：declaration gate not verified")
        return gate
    gate.row("fixture", "present", fixture_rel)
    report = repo / report_rel
    if not report.is_file():
        gate.fail("declaration", None, report_rel,
                  ":common:test 已运行 ManagedDeclarationCoverageGateTest",
                  "缺少 declaration gate 报告：not verified（跑 :common:test --tests "
                  "com.tkisor.nekojs.core.api.ManagedDeclarationCoverageGateTest）")
        return gate
    data = json.loads(report.read_text(encoding="utf-8"))
    for row in data.get("rows", []):
        gate.row("declaration", "derived", row)
    for failure in data.get("failures", []):
        gate.fail("declaration", None, report_rel, "0 declaration gaps", failure)
    return gate


# ---------------------------------------------------------------- Node reports
# Check each configured node's test results, artifacts, source-roots-<node>.json
# and gate reports. Missing evidence leaves that check unverified.

def sha256_prefix(path, length=16):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()[:length]


def gate_nodes(repo=REPO):
    """五节点 check/artifact/source trace 进同一报告（票 33 AC6）。

    输入 = 各节点 check 结果（Test XML）、制品（名字 + 大小 + sha256）、source trace
    （build/nekojs-gates/source-roots.json）与两个节点内 gate 报告。任何一项缺失 =
    not verified 并逐条列出，绝不静默省略（尤其 Fabric artifact 与已声明能力 smoke）。
    """
    gate = Gate("node-report", "build-convention owner",
                ["versions/<node>/build/test-results/", "versions/<node>/build/libs/",
                 "versions/<node>/build/nekojs-gates/"])
    artifact_prefix = {"neoforge": "nekojs-neoforge-", "fabric": "nekojs-fabric-"}

    for node in parse_nodes(repo):
        node_id = node["id"]
        build = repo / "versions" / node_id / "build"
        if not build.is_dir():
            gate.fail(node_id, node_id, "versions/" + node_id + "/build",
                      "节点已构建（check + artifact + source trace 可观测）",
                      "build 目录不存在：本报告对该节点是 not verified，不做任何通过推断")
            continue

        # Count only the test task here. The platform gate reports its own results separately.
        results = sorted((build / "test-results" / "test").glob("TEST-*.xml")) \
            if (build / "test-results" / "test").is_dir() else []
        tests = failures = 0
        for xml in results:
            head = xml.read_text(encoding="utf-8", errors="replace")[:400]
            m = re.search(r'tests="(\d+)".*?failures="(\d+)"', head)
            if m:
                tests += int(m.group(1))
                failures += int(m.group(2))
        if not results:
            gate.fail(node_id, node_id, "versions/" + node_id + "/build/test-results",
                      "节点 check 结果可观测",
                      "没有 test-results XML：该节点 check 结果 not verified")
        elif failures:
            gate.fail(node_id, node_id, "versions/" + node_id + "/build/test-results",
                      "0 failing tests", "%d failing of %d executed" % (failures, tests))
        else:
            gate.row(node_id, "check", "%d suites / %d tests / 0 failed" % (len(results), tests))

        jars = sorted((build / "libs").glob("*.jar")) if (build / "libs").is_dir() else []
        jars = [j for j in jars if not re.search(r"-(sources|javadoc|dev|plain|server)\.jar$", j.name)]
        prefix = artifact_prefix.get(node["platform"], "?")
        matched = [j for j in jars if j.name.startswith(prefix)]
        if not matched:
            gate.fail(node_id, node_id, "versions/" + node_id + "/build/libs",
                      prefix + "*.jar",
                      "节点制品缺失：artifact 验证对该节点 not verified"
                      + ("（Fabric artifact 验证不得静默省略）" if node["platform"] == "fabric"
                         else ""))
        else:
            jar = matched[0]
            gate.row(node_id, "artifact", "%s size=%d sha256=%s"
                     % (jar.name, jar.stat().st_size, sha256_prefix(jar)))

        trace = build / "nekojs-gates" / ("source-roots-%s.json" % node_id)
        if trace.is_file():
            data = json.loads(trace.read_text(encoding="utf-8"))
            gate.row(node_id, "source-trace", "java=%d resources=%d"
                     % (len(data.get("java", [])), len(data.get("resources", []))))
        else:
            gate.fail(node_id, node_id,
                      "versions/" + node_id + "/build/nekojs-gates/source-roots-%s.json" % node_id,
                      "source trace 已记录",
                      "缺少 source-roots 探针输出：source trace not verified（跑 "
                      "tools/nekojs-ci-gates.py source-roots --node " + node_id + "）")

        for name in ("spec-coverage", "event-surface"):
            report = build / "nekojs-gates" / ("%s-%s.json" % (name, node_id))
            if not report.is_file():
                gate.fail(node_id, node_id, str(report.relative_to(repo)),
                          name + " gate 已运行", "缺少 " + name + " gate 报告：not verified")
                continue
            data = json.loads(report.read_text(encoding="utf-8"))
            failures = data.get("failures") or []
            if failures:
                gate.row(node_id, name, "%d rows / %d failures" % (len(data.get("rows", [])),
                                                                   len(failures)))
                # Preserve each failure with its node, input, expectation and owner.
                for index, failure in enumerate(failures, start=1):
                    gate.fail(node_id, node_id, str(report.relative_to(repo)),
                              "%s gate 0 failure" % name,
                              "failure[%d/%d] %s" % (index, len(failures), failure))
            else:
                gate.row(node_id, name, "%d rows / 0 failures" % len(data.get("rows", [])))
    return gate


# ---------------------------------------------------------------- Source-root probe

def gradle_wrapper(repo):
    """按平台选 Gradle wrapper。

    票 33 review F5：CI 跑在 ubuntu-latest，硬编码 gradlew.bat 会让新步骤在 Linux 上必红，
    且 build/nekojs-gates-report.json 永远不产出。Windows 用 .bat，其余用 shell 脚本。
    """
    name = "gradlew.bat" if sys.platform.startswith("win") else "./gradlew"
    return str(repo / name) if name.endswith(".bat") else name


def source_roots(repo, node):
    """source-roots <node>：用 Gradle init-script 读出该节点实际挂载的 source roots。

    事实源 = 构建配置（不是手写清单）：探针把 main sourceSet 的 srcDirs 直接写盘为
    versions/<node>/build/nekojs-gates/source-roots-<node>.json，供 gate_nodes 消费。
    stdout 只作人读摘要，不作为解析输入（避免 Windows 管道截断被误当成"没有输入"）。

    票 33 review F2/F5：失败时**不 raise**（否则 set -euo pipefail 会在跑到 all 之前退出），
    而是按统一格式打一条带 node/input/expected/owner 的诊断并返回非零。
    """
    command = [gradle_wrapper(repo), "--quiet", "-I",
               str(repo / "tools/nekojs-source-roots.init.gradle"), ":%s:help" % node]
    try:
        # POSIX shells treat the remaining list items as shell arguments, not Gradle arguments.
        # Only the Windows batch wrapper needs shell dispatch.
        out = subprocess.run(command, cwd=str(repo), capture_output=True, text=True,
                             shell=sys.platform.startswith("win"))
    except OSError as failure:
        print("FAIL source-roots subject=%s node=%s input=tools/nekojs-source-roots.init.gradle "
              "expected=source-roots-%s.json owner=build-convention owner :: "
              "could not start Gradle: %s" % (node, node, node, failure))
        return 1
    target = repo / "versions" / node / "build" / "nekojs-gates" / ("source-roots-%s.json" % node)
    if out.returncode != 0 or not target.is_file():
        print("FAIL source-roots subject=%s node=%s input=%s expected=探针产出 source-roots-%s.json "
              "owner=build-convention owner :: gradle 退出 %s；stdout 尾部 %r；stderr 尾部 %r"
              % (node, node, "tools/nekojs-source-roots.init.gradle", node, out.returncode,
                 out.stdout[-400:], out.stderr[-400:]))
        return 1
    data = json.loads(target.read_text(encoding="utf-8"))
    print("source-roots: %s java=%d resources=%d" % (node, len(data["java"]), len(data["resources"])))
    for path in data["java"]:
        print("  java      " + path)
    for path in data["resources"]:
        print("  resources " + path)
    return 0


# ---------------------------------------------------------------- selftest

@contextlib.contextmanager
def _selftest_copy(repo):
    with tempfile.TemporaryDirectory() as tmp:
        copy = Path(tmp) / "repo"
        shutil.copytree(repo, copy, symlinks=True, ignore=shutil.ignore_patterns(
            ".git", "build", ".gradle", "node_modules"))
        yield copy


def selftest(repo=REPO):
    """在仓库副本上植入故障，逐条证明对应 gate 会变红（票 33 AC8 的可运行检查）。

    每个 case 都对应一条 review finding；副本复制忽略 build/，因此涉及"节点已构建"的
    case 会显式铺设所需的最小产物。
    """
    import io

    problems = []

    def expect_fail(label, mutate, gate_fn, expect_check, expected_details=()):
        with _selftest_copy(repo) as copy:
            mutate(copy)
            try:
                gate = gate_fn(copy)
            except SystemExit as error:
                problems.append("%s: gate 直接退出（应输出可定位诊断）%s" % (label, error))
                return
        hits = [f for f in gate.failures if f["check"] == expect_check]
        if not hits:
            problems.append("%s: gate 未变红（期望 %s；实际 failures=%d）"
                            % (label, expect_check, len(gate.failures)))
            return
        # Require every expected diagnostic, not just the first failure.
        details = [f["detail"] for f in hits]
        missing = [d for d in expected_details if not any(d in detail for detail in details)]
        if missing:
            problems.append("%s: 报告吞掉了 failure 条目 %s（实际 %d 条）"
                            % (label, missing, len(hits)))
            return
        shown = hits[0]
        for detail_key in expected_details:
            match = [h for h in hits if detail_key in h["detail"]]
            if match:
                shown = match[0]
                break
        print("  OK   %-30s -> %s" % (label, shown["detail"][:68].strip()))

    def break_subset(copy):
        """AC4：从全节点 build matrix 里划掉一个节点。"""
        target = copy / WORKFLOW
        target.write_text(target.read_text(encoding="utf-8")
                          .replace("- node: 26.2.0-fabric", "- node: removed-node"), encoding="utf-8")

    def break_fabric_processor_unwired(copy):
        """Remove :common-api-processor wiring from Fabric convention."""
        target = copy / "buildSrc/src/main/kotlin/nekojs.fabric-node.gradle.kts"
        text = target.read_text(encoding="utf-8")
        target.write_text(text.replace('annotationProcessor(project(":common-api-processor"))',
                                       '// annotationProcessor(project(":common-api-processor"))'),
                          encoding="utf-8")

    def break_fabric_loader_option_comment(copy):
        """Comment out -Anekojs.loader=fabric in Fabric convention."""
        target = copy / "buildSrc/src/main/kotlin/nekojs.fabric-node.gradle.kts"
        text = target.read_text(encoding="utf-8")
        target.write_text(text.replace('"-Anekojs.loader=fabric",',
                                       '// "-Anekojs.loader=fabric",'), encoding="utf-8")

    def break_fabric_mc_option_comment(copy):
        """Comment out -Anekojs.mc in Fabric convention."""
        target = copy / "buildSrc/src/main/kotlin/nekojs.fabric-node.gradle.kts"
        text = target.read_text(encoding="utf-8")
        target.write_text(text.replace('"-Anekojs.mc=$mcVersion",',
                                       '// "-Anekojs.mc=$mcVersion",'), encoding="utf-8")

    def break_obsolete_platform_tag(copy):
        """Re-introduce obsolete deps.platform_tag in a version node."""
        target = copy / "versions/26.1.2-fabric/gradle.properties"
        text = target.read_text(encoding="utf-8")
        target.write_text(text + "\ndeps.platform_tag=fab26\n", encoding="utf-8")

    def break_missing_minecraft_prop(copy):
        """Remove deps.minecraft from a version node."""
        target = copy / "versions/26.1.2-fabric/gradle.properties"
        text = target.read_text(encoding="utf-8")
        target.write_text(re.sub(r"^deps\.minecraft=.*\n?", "", text, flags=re.M), encoding="utf-8")

    def break_processor_mc_option_decl(copy):
        """Remove MC_OPTION declaration from SpecCoverageProcessor."""
        target = copy / ("common-api-processor/src/main/java/com/tkisor/nekojs/api/spec/processor/"
                         "SpecCoverageProcessor.java")
        text = target.read_text(encoding="utf-8")
        target.write_text(text.replace('static final String MC_OPTION = "nekojs.mc";',
                                       '// removed MC_OPTION'), encoding="utf-8")

    def break_neoforge_option_comment(copy):
        """F4 false-pass guard: real compiler arg commented out while comment still contains the flag."""
        target = copy / "buildSrc/src/main/kotlin/nekojs.neoforge-node.gradle.kts"
        text = target.read_text(encoding="utf-8")
        target.write_text(text.replace('"-Anekojs.loader=neoforge",',
                                       '// "-Anekojs.loader=neoforge",'), encoding="utf-8")

    def lay_node_evidence(copy, node, prefix, failures=None, omit=None):
        """给某节点铺设最小 gate + check + artifact 证据。"""
        build = copy / "versions" / node / "build"
        (build / "test-results/test").mkdir(parents=True, exist_ok=True)
        (build / "test-results/test/TEST-Stub.xml").write_text(
            '<testsuite name="Stub" tests="1" failures="0" errors="0"/>', encoding="utf-8")
        (build / "libs").mkdir(parents=True, exist_ok=True)
        (build / "libs" / ("%s0.jar" % prefix)).write_bytes(b"x")
        gates = build / "nekojs-gates"
        gates.mkdir(parents=True, exist_ok=True)
        if omit != "source-roots":
            (gates / ("source-roots-%s.json" % node)).write_text(
                json.dumps({"node": node, "java": ["src/main/java"], "resources": []}),
                encoding="utf-8")
        if omit != "event-surface":
            (gates / ("event-surface-%s.json" % node)).write_text(
                json.dumps({"node": node, "rows": [], "failures": failures or []},
                           ensure_ascii=False), encoding="utf-8")
        if omit != "spec-coverage":
            (gates / ("spec-coverage-%s.json" % node)).write_text(
                json.dumps({"node": node, "rows": [], "failures": []}, ensure_ascii=False),
                encoding="utf-8")

    def break_multi_failure(copy):
        """F2：单节点报告带多条 failure，必须逐条出现在同一报告里。"""
        lay_node_evidence(copy, "26.2.0-fabric", "nekojs-fabric-26.2-", failures=[
            "missing-binding domain=A node=26.2.0-fabric",
            "missing-binding domain=B node=26.2.0-fabric",
            "member-drift domain=C node=26.2.0-fabric",
        ])

    def break_nodes_missing(copy):
        """AC3/AC6：节点看起来已构建，但没有 source trace -> 必须记 not verified。"""
        lay_node_evidence(copy, "26.2.0-fabric", "nekojs-fabric-26.2-", omit="source-roots")

    def break_declaration_gap(copy):
        target = copy / "common/build/nekojs-gates"
        target.mkdir(parents=True, exist_ok=True)
        (target / "declaration-parity.json").write_text(json.dumps(
            {"rows": ["members=141"],
             "failures": ["missing-member owner=Text member=of owner_ref=Managed Surface/Probe owner"]}),
            encoding="utf-8")

    def break_declaration_missing(copy):
        target = copy / "common/build/nekojs-gates"
        target.mkdir(parents=True, exist_ok=True)

    print("selftest（每个 case 在临时副本上植入故障）:")
    expect_fail("ci-subset 漏节点", break_subset, gate_subsets, "ci-subset-consistency")
    expect_fail("fabric processor unwired", break_fabric_processor_unwired, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("fabric loader option commented", break_fabric_loader_option_comment, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("fabric mc option commented", break_fabric_mc_option_comment, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("obsolete platform_tag present", break_obsolete_platform_tag, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("deps.minecraft missing", break_missing_minecraft_prop, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("processor MC_OPTION missing", break_processor_mc_option_decl, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("neoforge loader option commented (F4)", break_neoforge_option_comment, gate_processor,
                "spec-coverage-processor-wiring")
    expect_fail("节点报告多条 failure（F2）", break_multi_failure, gate_nodes, "node-report",
                expected_details=("domain=A", "domain=B", "domain=C"))
    # Check the missing trace itself, not an unrelated build failure on another node.
    expect_fail("节点无 source trace（AC3/AC6）", break_nodes_missing, gate_nodes, "node-report",
                expected_details=("source trace not verified",))
    expect_fail("declaration 报告带缺口（AC2）", break_declaration_gap, gate_declaration,
                "declaration-parity")
    expect_fail("declaration 报告缺失（AC2）", break_declaration_missing, gate_declaration,
                "declaration-parity")

    def check_source_roots_diagnostic():
        """F5：wrapper/探针不可用时必须打可定位诊断 + 非零返回，而不是 raise。"""
        with _selftest_copy(repo) as copy:
            # Remove both wrappers from the fixture to exercise the launch failure on any platform.
            for name in ("gradlew.bat", "gradlew"):
                wrapper = copy / name
                if wrapper.exists():
                    wrapper.unlink()
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                code = source_roots(copy, "26.2.0-fabric")
        text = captured.getvalue().strip()
        line = text.splitlines()[-1] if text else ""
        if code == 0:
            problems.append("source-roots 未变红（wrapper/探针失败被当成成功）")
        elif not (line.startswith("FAIL source-roots") and "node=26.2.0-fabric" in line
                  and "input=" in line and "expected=" in line and "owner=" in line):
            problems.append("source-roots 失败诊断格式不含 node/input/expected/owner: %r" % line)
        else:
            print("  OK   %-30s -> %s" % ("source-roots 失败诊断（F5）", line[:68].strip()))

    check_source_roots_diagnostic()

    if problems:
        for line in problems:
            print("  FAIL " + line)
        return 1
    print("selftest 全部通过：每个 gate 都会因对应输入变化而变红")
    return 0


# ---------------------------------------------------------------- Command-line entry point

def main():
    parser = argparse.ArgumentParser(description="NekoJS 工单 33 build/CI gate（只读）")
    parser.add_argument("command", choices=["all", "subsets", "processor", "declaration",
                                            "nodes", "source-roots", "selftest"])
    parser.add_argument("--json", action="store_true", help="输出机器可读 JSON（供 CI 汇总）")
    parser.add_argument("--node", help="source-roots：节点名")
    parser.add_argument("--out", help="all：把 JSON 报告写到该路径")
    args = parser.parse_args()

    if args.command == "selftest":
        return selftest()
    if args.command == "source-roots":
        if not args.node:
            print("FAIL source-roots subject=<none> node=<none> input=命令行 expected=--node <节点名> "
                  "owner=build-convention owner :: 缺少 --node")
            return 1
        return source_roots(REPO, args.node)

    registry = {"subsets": gate_subsets, "processor": gate_processor,
                "declaration": gate_declaration, "nodes": gate_nodes}
    gates = ([gate_subsets(), gate_processor(), gate_declaration(), gate_nodes()]
             if args.command == "all" else [registry[args.command]()])

    payload = {"gates": [g.report() for g in gates]}
    if args.out:
        target = REPO / args.out
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n",
                          encoding="utf-8")

    if args.json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        for gate in gates:
            print("== %s (owner=%s) -> %s" % (gate.check, gate.owner, gate.state))
            for row in gate.rows:
                print("   %-16s %-16s %s" % (row["subject"], row["state"], row["evidence"]))
            for failure in gate.failures:
                print("   FAIL %s subject=%s node=%s input=%s expected=%s owner=%s :: %s" % (
                    failure["check"], failure["subject"], failure.get("node"),
                    failure["input"], failure["expected"], failure["owner"], failure["detail"]))
        failed = sum(len(g.failures) for g in gates)
        print("\n结果：%d 个 check，%d 个失败条目" % (len(gates), failed))
    return 1 if any(g.failures for g in gates) else 0


if __name__ == "__main__":
    sys.exit(main())
