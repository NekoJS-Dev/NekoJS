"""Exercise the bundled graph CLI only in isolated temporary projects."""

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


CLI = Path(__file__).resolve().parents[1] / ".arch" / "scripts" / "arch_cli.py"


class ArchCliTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.arch = self.root / ".arch"
        self.cli("init", "--seed", "test", "--mode", "advanced")

    def cli(self, *args, expected=0):
        result = subprocess.run(
            [sys.executable, "-B", str(CLI), *args], cwd=self.root,
            env=dict(os.environ, PYTHONUTF8="1"), text=True, encoding="utf-8", capture_output=True, timeout=30,
        )
        self.assertEqual(expected, result.returncode, result.stderr + result.stdout)
        return result.stdout if expected == 0 else result.stderr

    def shadow(self, *args):
        return subprocess.run(
            ["git", "--git-dir=.arch/shadow.git", "--work-tree=.", *args], cwd=self.root,
            text=True, encoding="utf-8", capture_output=True, check=True, timeout=15,
        ).stdout

    def test_focus_distinguishes_backlog_only_and_empty_graphs(self):
        nodes = ("core_transform", "entry_input", "final_output")
        for node in nodes:
            self.cli("deactivate", "--node", node)
        focus = self.cli("focus")
        self.assertIn("focus --node", focus)
        self.assertIn("fog_backlog", focus)
        for node in nodes:
            self.assertIn(node, focus)
        self.assertIn('"status": "fog"', self.cli("focus", "--node", nodes[0]))
        graph = self.arch / "graph.json"
        graph.write_text(json.dumps({"nodes": [], "edges": [], "step": 5}), encoding="utf-8")
        empty = self.cli("focus")
        self.assertNotIn("fog_backlog", empty)
        self.assertNotIn("focus --node", empty)

    def test_task_requires_finalized_active_node(self):
        node = ("--node", "core_transform")
        self.assertIn("collapse", self.cli("export-task", *node, expected=1))
        self.cli("deactivate", *node)
        self.assertIn("collapse", self.cli("export-task", *node, expected=1))
        self.cli("activate", *node)
        self.assertIn("collapse", self.cli("export-task", *node, expected=1))
        self.cli("collapse", *node, "--label", "Transform", "--spec", "Normalize the input")
        task = json.loads(self.cli("export-task", *node))
        self.assertEqual("Normalize the input", task["target_node"]["spec"])

    def test_state_snapshots_include_removals_and_exclude_unrelated_files(self):
        target = self.arch / "grounding.json"
        self.assertIn(".arch/grounding.json", self.shadow("ls-files"))
        target.rename(self.root / "moved.json")
        (self.arch / "dashboard.html").write_text("untracked", encoding="utf-8")
        self.cli("add-node", "--node", "extra", "--label", "Extra", "--status", "fog", "--spec", "Later")
        tree = self.shadow("ls-tree", "-r", "--name-only", "arch-step-02")
        self.assertNotIn(".arch/grounding.json", tree)
        self.assertNotIn(".arch/dashboard.html", tree)
        self.assertIn(".arch/graph.json", tree)
        self.assertEqual("", self.shadow("status", "--porcelain", "--untracked-files=no"))
        target.write_text('{"sources": ["new"]}\n', encoding="utf-8")
        self.cli("deactivate", "--node", "core_transform")
        self.assertIn('"new"', self.shadow("show", "HEAD:.arch/grounding.json"))
        self.cli("fork", "--from-tag", "arch-step-02")
        self.assertFalse(target.exists())
        self.assertEqual("untracked", (self.arch / "dashboard.html").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
