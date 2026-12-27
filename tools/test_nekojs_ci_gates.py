"""Checks restored CI evidence and workflow behavior without launching Gradle."""

import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location("ci_gates", Path(__file__).with_name("nekojs-ci-gates.py"))
gates = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gates)


class SourceRootsInvocationTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix="nekojs repo ")
        self.addCleanup(temporary.cleanup)
        self.repo = Path(temporary.name)
        self.node = "26.2.0-fabric"

    def write_report(self):
        target = self.repo / "versions" / self.node / "build/nekojs-gates" / (
            "source-roots-%s.json" % self.node)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps({"node": self.node, "java": ["src/main/java"],
                                      "resources": ["src/main/resources"]}), encoding="utf-8")

    def run_probe(self, platform, returncode=0, error=None):
        output = io.StringIO()
        completed = subprocess.CompletedProcess([], returncode, stdout="Gradle output", stderr="Gradle error")
        with patch.object(gates.sys, "platform", platform), \
                patch.object(gates.subprocess, "run", return_value=completed, side_effect=error) as run, \
                contextlib.redirect_stdout(output):
            code = gates.source_roots(self.repo, self.node)
        return code, output.getvalue(), run

    def test_posix_passes_the_full_argument_list_without_a_shell(self):
        self.write_report()
        for platform in ("linux", "darwin"):
            with self.subTest(platform=platform):
                code, _, run = self.run_probe(platform)
                self.assertEqual(0, code)
                run.assert_called_once_with(
                    ["./gradlew", "--quiet", "-I", str(self.repo / "tools/nekojs-source-roots.init.gradle"),
                     ":26.2.0-fabric:help"],
                    cwd=str(self.repo), capture_output=True, text=True, shell=False)

    def test_windows_retains_batch_wrapper_shell_dispatch(self):
        self.write_report()
        code, _, run = self.run_probe("win32")
        self.assertEqual(0, code)
        run.assert_called_once_with(
            [str(self.repo / "gradlew.bat"), "--quiet", "-I",
             str(self.repo / "tools/nekojs-source-roots.init.gradle"), ":26.2.0-fabric:help"],
            cwd=str(self.repo), capture_output=True, text=True, shell=True)

    def test_missing_wrapper_returns_a_locatable_failure(self):
        code, output, _ = self.run_probe("linux", error=FileNotFoundError("wrapper missing"))
        self.assertEqual(1, code)
        for field in ("FAIL source-roots", "node=26.2.0-fabric", "input=", "expected=", "owner=",
                      "could not start Gradle"):
            self.assertIn(field, output)

    def test_failed_gradle_does_not_accept_an_existing_report(self):
        self.write_report()
        code, output, _ = self.run_probe("linux", returncode=2)
        self.assertEqual(1, code)
        self.assertIn("FAIL source-roots", output)
        self.assertIn("Gradle error", output)

    def test_successful_exit_without_a_report_still_fails(self):
        code, output, _ = self.run_probe("linux")
        self.assertEqual(1, code)
        self.assertIn("FAIL source-roots", output)

    def test_successful_exit_with_wrong_node_or_incomplete_roots_fails(self):
        self.write_report()
        report = next(self.repo.rglob("source-roots-*.json"))
        for contents in ('{"node":"other","java":["src"],"resources":["res"]}',
                         '{"node":"26.2.0-fabric","java":["src"]}', '{'):
            with self.subTest(contents=contents):
                report.write_text(contents, encoding="utf-8")
                code, output, _ = self.run_probe("linux")
                self.assertEqual(1, code)
                self.assertIn("FAIL source-roots", output)
                self.assertIn(report.name, output)


class RestoredNodeEvidenceTest(unittest.TestCase):
    NODE = "26.2.0-fabric"
    OK = '<testsuite tests="1" failures="0"><testcase/></testsuite>'
    FAIL = '<testsuite failures="1"\n tests="1"><testcase><failure/></testcase></testsuite>'
    ERROR = '<testsuite tests="1" failures="0" errors="1"><testcase><error/></testcase></testsuite>'
    SKIP = '<testsuite tests="1" failures="0" skipped="1"><testcase><skipped/></testcase></testsuite>'

    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.repo = Path(temporary.name)
        (self.repo / "settings.gradle.kts").write_text(
            f'version("{self.NODE}", "26.2").buildscript = "fabric.gradle.kts"\n', encoding="utf-8")
        (self.repo / "gradle.properties").write_text("mod_version=1.2\n", encoding="utf-8")
        version = self.repo / "versions" / self.NODE
        version.mkdir(parents=True)
        (version / "gradle.properties").write_text("deps.platform=fabric\ndeps.minecraft=26.2\n", encoding="utf-8")
        self.build = gates._lay_node_evidence(self.repo)
        self.xml = self.build / "test-results/test/TEST-Stub.xml"
        self.platform = (self.build / "test-results/platformGateTest"
                         / "TEST-com.tkisor.nekojs.platform.DeclaredEventSurfaceGoldenTest.xml")
        self.assertEqual([], gates.gate_nodes(self.repo).failures)

    def check_fails(self, path):
        gate = gates.gate_nodes(self.repo)
        self.assertEqual("fail", gate.state)
        self.assertTrue(any(f["node"] == self.NODE and f["input"].endswith(path.name) for f in gate.failures),
                        gate.failures)
        return gate

    def test_xml_counts_cases_across_suites_and_files_without_matching_comments(self):
        self.xml.write_text('<!-- tests="99" failures="99" -->' + self.OK, encoding="utf-8")
        self.assertEqual([], gates.gate_nodes(self.repo).failures)
        mixed = self.xml.with_name("TEST-Mixed.xml")
        mixed.write_text(" " * 420 + "<testsuites>" + self.SKIP + self.FAIL + self.ERROR + "</testsuites>",
                         encoding="utf-8")
        gate = self.check_fails(mixed)
        summary = next(row["evidence"] for row in gate.rows if row["state"] == "check")
        self.assertEqual("4 suites / 3 executed / 1 skipped / 1 failed / 1 errors", summary)
        self.assertEqual(2, len(gate.failures))

    def test_a_passing_file_does_not_mask_invalid_junit_evidence(self):
        extra = self.xml.with_name("TEST-Extra.xml")
        for xml in ("", self.OK[:-1], "<other/>", "<testsuites/>", '<testsuite tests="0" failures="0"/>',
                    self.FAIL.replace('failures="1"', ""), self.OK.replace('tests="1"', ""),
                    self.OK.replace('tests="1"', 'tests="-1"'), self.OK.replace("<testcase/>", ""),
                    self.FAIL.replace('failures="1"', 'failures="0"'),
                    self.ERROR.replace('errors="1"', 'errors="0"'),
                    '<testsuites tests="0">' + self.OK + '</testsuites>',
                    '<testsuites>' + self.OK + '<error/></testsuites>',
                    self.OK.replace("<testcase/>", "<testcase/><error/>")):
            with self.subTest(xml=xml):
                extra.write_text(xml, encoding="utf-8")
                self.check_fails(extra)

    def test_missing_suite_counts_do_not_steal_counts_from_the_next_suite(self):
        self.xml.write_text("<testsuites>" + self.OK.replace(' failures="0"', "") + self.FAIL + self.FAIL
                            + "</testsuites>", encoding="utf-8")
        gate = self.check_fails(self.xml)
        summary = next(row["evidence"] for row in gate.rows if row["state"] == "check")
        self.assertEqual("3 suites / 3 executed / 0 skipped / 2 failed / 0 errors / 1 invalid reports", summary)

    def test_ordinary_and_platform_tasks_must_both_have_executed(self):
        self.xml.write_text(self.SKIP, encoding="utf-8")
        self.check_fails(self.xml.parent)
        self.xml.unlink()
        self.check_fails(self.xml.parent)
        self.xml.write_text(self.OK, encoding="utf-8")
        self.platform.write_text(self.FAIL, encoding="utf-8")
        self.check_fails(self.platform)
        self.platform.unlink()
        gate = self.check_fails(self.platform.parent)
        self.assertIn("DeclaredEventSurfaceGoldenTest", gate.failures[0]["detail"])

    def test_report_identity_and_required_fields(self):
        for name, fields in {
            "source-roots": {"java": [], "resources": "res"},
            "event-surface": {"check": "spec-coverage", "domains": 0, "rows": [], "failures": None},
            "spec-coverage": {"check": "event-surface", "loader": "neoforge", "mcVersion": "26.2.0",
                              "rows": [""], "failures": "none"},
            "declared-event-surface": {"check": "event-surface", "groups": [], "registeredInScope": 3,
                                       "clientMembers": -1, "startupMembers": True, "serverMembers": None,
                                       "failures": ["unexpected failure"]},
        }.items():
            path = self.build / "nekojs-gates" / f"{name}-{self.NODE}.json"
            data = json.loads(path.read_text(encoding="utf-8"))
            for key, wrong in dict(fields, node="26.3.0-fabric").items():
                with self.subTest(report=name, key=key):
                    path.write_text(json.dumps({**data, key: wrong}), encoding="utf-8")
                    self.check_fails(path)
                    if key in data:
                        path.write_text(json.dumps({k: v for k, v in data.items() if k != key}), encoding="utf-8")
                        self.check_fails(path)
            for invalid in ("[]", "{", "null", '{"node": "wrong", ' + json.dumps(data)[1:]):
                path.write_text(invalid, encoding="utf-8")
                self.check_fails(path)
            path.unlink()
            self.check_fails(path)
            path.write_text(json.dumps(data), encoding="utf-8")

    def test_event_rows_are_bound_to_their_node_and_count_only_registered_domains(self):
        path = self.build / "nekojs-gates" / f"event-surface-{self.NODE}.json"
        data = json.loads(path.read_text(encoding="utf-8"))
        data["rows"].append(f"domain=OtherEvents node={self.NODE} state=not-verified buses=-")
        path.write_text(json.dumps(data), encoding="utf-8")
        gate = gates.gate_nodes(self.repo)
        self.assertEqual([], gate.failures)
        self.assertIn("2 rows / registered domains=1", next(row["evidence"] for row in gate.rows
                                                           if row["state"] == "event-surface"))
        data["rows"][0] = data["rows"][0].replace(self.NODE, "26.3.0-fabric")
        path.write_text(json.dumps(data), encoding="utf-8")
        self.check_fails(path)

    def test_bad_report_keeps_all_failures_and_cli_returns_a_json_diagnostic(self):
        path = self.build / "nekojs-gates" / f"event-surface-{self.NODE}.json"
        path.write_text(json.dumps({"check": "event-surface", "node": self.NODE, "rows": [],
                                    "failures": ["one", "two"]}), encoding="utf-8")
        gate = self.check_fails(path)
        self.assertEqual(["failure[1/2] one", "failure[2/2] two"], [f["detail"] for f in gate.failures[:2]])
        script = self.repo / "tools/nekojs-ci-gates.py"
        script.parent.mkdir()
        shutil.copyfile(gates.__file__, script)
        run = subprocess.run([sys.executable, "-B", str(script), "nodes", "--json"],
                             capture_output=True, text=True, timeout=30)
        self.assertEqual(1, run.returncode, run.stderr)
        self.assertEqual({"gates": [gate.report()]}, json.loads(run.stdout))

    def test_a_stale_jar_cannot_replace_the_configured_version(self):
        current = self.build / "libs/nekojs-fabric-26.2-1.2.jar"
        current.with_name("nekojs-fabric-26.2-1.1.jar").write_bytes(b"old")
        current.with_name("nekojs-fabric-26.3-1.2.jar").write_bytes(b"other")
        gate = gates.gate_nodes(self.repo)
        self.assertEqual([], gate.failures)
        self.assertIn(current.name, next(row["evidence"] for row in gate.rows if row["state"] == "artifact"))
        current.unlink()
        self.check_fails(current)

    def test_common_declaration_report_has_its_own_required_identity_and_rows(self):
        fixture = self.repo / "common/src/test/resources/nekojs/platform-gates/declaration-parity.txt"
        fixture.parent.mkdir(parents=True)
        fixture.write_text("members=1", encoding="utf-8")
        report = self.repo / "common/build/nekojs-gates/declaration-parity.json"
        report.parent.mkdir(parents=True)
        payload = {"check": "declaration-parity", "rows": ["members=1"], "failures": []}
        report.write_text(json.dumps(payload), encoding="utf-8")
        self.assertEqual([], gates.gate_declaration(self.repo).failures)
        for changes in ({"check": "spec-coverage"}, {"rows": []}, {"failures": ["missing"]}, {"failures": None}):
            with self.subTest(changes=changes):
                report.write_text(json.dumps({**payload, **changes}), encoding="utf-8")
                self.assertEqual("fail", gates.gate_declaration(self.repo).state)


class WorkflowShellTest(unittest.TestCase):
    def setUp(self):
        git_bash = Path("C:/Program Files/Git/bin/bash.exe")
        self.bash = str(git_bash) if sys.platform == "win32" and git_bash.is_file() else shutil.which("bash")
        if not self.bash:
            self.skipTest("Bash is required to exercise the workflow")

    def run_step(self, name, root, **environment):
        workflow = (gates.REPO / gates.WORKFLOW).read_text(encoding="utf-8")
        step = workflow.split(f"      - name: {name}\n", 1)[1].split("\n      - name:", 1)[0]
        script = textwrap.dedent(step.split("        run: |\n", 1)[1])
        return subprocess.run([self.bash, "--noprofile", "--norc", "-c", script], cwd=root,
                              env=dict(os.environ, **environment), capture_output=True, text=True, timeout=90)

    def test_game_test_server_requires_a_positive_count(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            log = root / "versions/26.1.2/run/logs/latest.log"
            log.parent.mkdir(parents=True)
            for count, valid in (("0", False), ("?", False), ("1", True), ("12", True)):
                with self.subTest(count=count):
                    log.write_text(f"All {count} required tests passed :)\n", encoding="utf-8")
                    result = self.run_step("Assert tests passed", root)
                    self.assertEqual(valid, result.returncode == 0, result.stderr + result.stdout)

    def test_only_the_checked_jars_are_packaged_for_dev_and_release(self):
        for release, version, valid in (("false", "", True), ("true", "current", True), ("true", "old", False)):
            with self.subTest(release=release, version=version), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                (root / "gradle.properties").write_bytes(b"mod_version=current\n")
                expected = set()
                for node in gates.parse_nodes():
                    props = root / "versions" / node["id"] / "gradle.properties"
                    props.parent.mkdir(parents=True)
                    loader, mc = node["platform"], node["props"]["deps.minecraft"]
                    props.write_bytes(f"deps.platform={loader}\ndeps.minecraft={mc}\n".encode())
                    libs = root / "downloaded-nodes" / ("node-output-" + node["id"]) / "libs"
                    libs.mkdir(parents=True)
                    prefix = f"nekojs-{loader}-{mc}"
                    (libs / (prefix + "-current.jar")).write_bytes(b"current")
                    (libs / (prefix + "-old.jar")).write_bytes(b"old")
                    expected.add(prefix + ("-current.jar" if release == "true" else "-current-dev-abc.jar"))
                result = self.run_step("Prepare artifacts", root, IS_RELEASE=release,
                                       RELEASE_VERSION=version, SHORT_SHA="abc")
                self.assertEqual(valid, result.returncode == 0, result.stderr + result.stdout)
                self.assertEqual(expected if valid else set(), {p.name for p in (root / "artifacts").glob("*.jar")})

    def test_smoke_checks_the_entire_log_set_and_exit_status(self):
        script = Path(__file__).with_name("fabric-runtime-smoke.sh").resolve()
        node = "26.2.0-fabric"
        markers = "".join("FABRIC-CI-SMOKE: " + label + "\n" for label in [
            "startup bindings ok", "recipe input filters ok", "recipe JSON schema ok", "server started",
            "NBT binary round-trip ok", "spawnLightning ok, bolt=true", "shutdown requested"])
        fault = "Critical injection failure\n"
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            nested = root / "versions" / node / "run-server/logs/nested/latest.log"
            nested.parent.mkdir(parents=True)
            for label, console, log, status, expected in [
                ("pass", "Mixin exitOnError handler\n", markers, 0, 0),
                ("console error", fault, markers, 0, 1),
                ("log error", markers, fault, 0, 1),
                ("bolt missing", "", markers.replace("bolt=true", "bolt=false"), 0, 1),
                ("unexpected shutdown", "", markers.replace("shutdown requested", "early exit"), 0, 1),
                ("partial startup", "", markers.replace("startup bindings ok", "missing"), 0, 1),
                ("process failure", "", markers, 17, 17),
            ]:
                with self.subTest(label=label):
                    stub = root / "gradlew"
                    stub.write_text(f"#!/usr/bin/env bash\nprintf '%s' '{console}'\n"
                                    f"printf '%s' '{log}' > '{nested.relative_to(root).as_posix()}'\nexit {status}\n",
                                    encoding="utf-8", newline="\n")
                    stub.chmod(0o755)
                    result = subprocess.run([self.bash, "--noprofile", "--norc", script.as_posix(), node], cwd=root,
                                            capture_output=True, text=True, timeout=30)
                    self.assertEqual(expected, result.returncode, result.stderr + result.stdout)

    def test_smoke_ignores_old_rotated_and_appended_log_evidence(self):
        script = Path(__file__).with_name("fabric-runtime-smoke.sh").resolve()
        node = "26.4.0-fabric"
        markers = "".join("FABRIC-CI-SMOKE: " + label + "\n" for label in [
            "startup bindings ok", "recipe input filters ok", "recipe JSON schema ok", "server started",
            "NBT binary round-trip ok", "spawnLightning ok, bolt=true", "shutdown requested"])
        fault = "Critical injection failed\n"
        for historical, current, expected in [(markers, "", 1), (fault, markers, 0), (markers, fault, 1)]:
            with self.subTest(expected=expected, current=current), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                logs = root / "versions" / node / "run-server/logs/nekojs"
                (logs / "old").mkdir(parents=True)
                for name in ("old/previous.log", "static.log", "append.log", "rotate.log"):
                    (logs / name).write_text(historical, encoding="utf-8", newline="\n")
                stub = root / "gradlew"
                stub.write_text("#!/usr/bin/env bash\nset -e\n"
                                f"cd '{logs.relative_to(root).as_posix()}'\n"
                                "mv rotate.log old/rotate.log\n"
                                f"printf 'new line\\n%s' '{current}' >> append.log\n",
                                encoding="utf-8", newline="\n")
                stub.chmod(0o755)
                result = subprocess.run([self.bash, "--noprofile", "--norc", script.as_posix(), node],
                                        cwd=root, capture_output=True, text=True, timeout=30)
                self.assertEqual(expected, result.returncode, result.stderr + result.stdout)
                self.assertEqual(historical, (logs / "old/rotate.log").read_text(encoding="utf-8"))

    def test_smoke_timeout_is_a_failure(self):
        script = Path(__file__).with_name("fabric-runtime-smoke.sh").resolve()
        with tempfile.TemporaryDirectory() as directory:
            stub = Path(directory) / "gradlew"
            stub.write_bytes(b"#!/usr/bin/env bash\nexec sleep 10\n")
            stub.chmod(0o755)
            result = subprocess.run([self.bash, "--noprofile", "--norc", script.as_posix(), "26.2.0-fabric"],
                                    cwd=directory, env=dict(os.environ, NEKOJS_FABRIC_SMOKE_TIMEOUT="1s"),
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(124, result.returncode, result.stderr + result.stdout)


class SelftestCopyTest(unittest.TestCase):
    def test_mutations_are_isolated_and_copies_are_released_on_exit(self):
        with tempfile.TemporaryDirectory() as repo:
            source = Path(repo) / "original"
            source.write_text("unchanged", encoding="utf-8")
            with gates._selftest_copy(repo) as copy:
                (copy / "original").write_text("changed", encoding="utf-8")
            self.assertFalse(copy.parent.exists())
            self.assertEqual("unchanged", source.read_text(encoding="utf-8"))

            with self.assertRaisesRegex(ValueError, "fixture failed"):
                with gates._selftest_copy(repo) as copy:
                    raise ValueError("fixture failed")
            self.assertFalse(copy.parent.exists())

    def test_partial_copy_is_removed_if_copying_fails(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(tempfile, "tempdir", tmp):
            with self.assertRaises(FileNotFoundError):
                with gates._selftest_copy(Path(tmp) / "missing"):
                    self.fail("The failed copy must not reach the gate")
            self.assertEqual([], list(Path(tmp).iterdir()))


class ActiveNodeMatrixGateTest(unittest.TestCase):
    def test_parse_nodes_and_subsets_cover_all_nine_nodes(self):
        expected = [
            "1.21.1", "26.1.2", "26.2.0", "26.3.0", "26.4.0",
            "26.1.2-fabric", "26.2.0-fabric", "26.3.0-fabric", "26.4.0-fabric",
        ]
        node_ids = [node["id"] for node in gates.parse_nodes()]
        self.assertEqual(expected, node_ids)
        self.assertEqual(expected, gates.SUBSET_SPEC["release-publish"]["expect"])
        self.assertEqual([], gates.SUBSET_SPEC["release-publish"]["skip"])
        subset_gate = gates.gate_subsets()
        self.assertEqual([], subset_gate.failures)
        processor_gate = gates.gate_processor()
        self.assertEqual([], processor_gate.failures)

    def test_fabric_release_requires_one_active_upload_with_matching_metadata(self):
        node = next(node for node in gates.parse_nodes() if node["id"] == "26.2.0-fabric")
        workflow = """  release:
    steps:
      - name: Create GitHub release
        uses: softprops/action-gh-release@v2
        with:
          files: artifacts/*.jar
  curseforge:
    steps:
"""
        step = """      - name: Publish Fabric 26.2 file
        uses: Kir-Antipov/mc-publish@v3.3
        with:
          curseforge-id: '1518701'
          files: artifacts/nekojs-fabric-26.2-*.jar
          loaders: fabric
          game-versions: 26.2
"""
        for broken in ("", step * 2, step.replace("files:", "# files:"),
                       step.replace("        uses:", "        if: false\n        uses:"),
                       step.replace("        uses:", "        continue-on-error: true\n        uses:"),
                       step.replace("loaders: fabric", "loaders: neoforge"),
                       step.replace("game-versions: 26.2", "game-versions: 26.2.0")):
            with self.subTest(step=broken):
                gate = gates.Gate("ci-subset-consistency", "test", [])
                gates.check_release_steps(gate, workflow + broken, [node])
                self.assertEqual(["26.2.0-fabric"], [failure["node"] for failure in gate.failures])

    def workflow_gate(self, before, after):
        original = (gates.REPO / gates.WORKFLOW).read_text(encoding="utf-8")
        self.assertIn(before, original)
        read_text = Path.read_text

        def modified(path, **kwargs):
            if path == gates.REPO / gates.WORKFLOW:
                return original.replace(before, after)
            return read_text(path, **kwargs)

        with patch.object(Path, "read_text", autospec=True, side_effect=modified):
            return gates.gate_subsets()

    def test_release_dependencies_are_checked_in_both_jobs(self):
        gate = self.workflow_gate("      - fabric-runtime-smoke\n", "")
        self.assertEqual({"release", "curseforge"}, {f["subject"] for f in gate.failures})

    def test_release_job_and_smoke_steps_cannot_be_disabled(self):
        gate = self.workflow_gate("github.event_name == 'push' && needs.analyze.outputs.is_release == 'true'",
                                  "false")
        self.assertEqual({"release", "curseforge"}, {f["subject"] for f in gate.failures})
        for name in ("Verify packaged Fabric artifact", "Run Fabric development runtime smoke"):
            with self.subTest(name=name):
                marker = f"      - name: {name}\n"
                gate = self.workflow_gate(marker, marker + "        if: false\n")
                self.assertEqual({"fabric-artifact-smoke"}, {f["subject"] for f in gate.failures})

    def test_duplicate_build_and_smoke_jobs_are_detected(self):
        for entry in ("          - node: 26.2.0-fabric\n", "          - 26.2.0-fabric\n"):
            with self.subTest(entry=entry):
                self.assertEqual("fail", self.workflow_gate(entry, entry * 2).state)


if __name__ == "__main__":
    unittest.main()
