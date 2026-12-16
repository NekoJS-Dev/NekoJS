"""Checks CI coverage, source-root probe arguments and failure reporting without launching Gradle."""

import contextlib
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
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
                       step.replace("loaders: fabric", "loaders: neoforge"),
                       step.replace("game-versions: 26.2", "game-versions: 26.2.0")):
            with self.subTest(step=broken):
                gate = gates.Gate("ci-subset-consistency", "test", [])
                gates.check_release_steps(gate, workflow + broken, [node])
                self.assertEqual(["26.2.0-fabric"], [failure["node"] for failure in gate.failures])


if __name__ == "__main__":
    unittest.main()
