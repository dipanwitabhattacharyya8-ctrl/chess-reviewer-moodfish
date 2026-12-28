#!/usr/bin/env python3
"""no_traces_check.py without a phone: the app's folder is one on this computer.

  python3 verification/test_no_traces_check.py
"""
import contextlib, hashlib, io, json, subprocess, sys, tempfile, unittest, zipfile
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import no_traces_check  # noqa: E402

ENGINE = "files/engine/1798402156-b82d852-99d6e1"


class Phone:
    """What Check asks a phone: its commands run in a folder that stands for the app's own."""
    def __init__(self, folder: Path):
        self.folder = folder

    def sh(self, *command, timeout=20.0):
        line = " ".join(command)
        if line.startswith(f"run-as {no_traces_check.PKG} sh -c "):
            return subprocess.run(line.split(" ", 2)[2], shell=True, cwd=self.folder, capture_output=True, text=True, errors="replace")
        return subprocess.CompletedProcess(command, 0, "", "")

    def now_logcat_ts(self):
        return ""

    def logcat_since(self, since):
        return ""


class NothingKept(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.app = Path(temp.name)
        # An engine as installed: the engine's own files hold moves and positions, stored as they are.
        zip_bytes = io.BytesIO()
        with zipfile.ZipFile(zip_bytes, "w") as z:
            z.writestr("moodfish/book.pyc", " e2e4 d2d4 ")
            z.writestr("chess/polyglot.pyc", " a7a8 ")
        self.engine = zip_bytes.getvalue()
        self.put(f"{ENGINE}/engine.zip", self.engine)
        self.put(f"{ENGINE}/manifest.json", json.dumps({"files": {"engine.zip": [len(self.engine), hashlib.sha256(self.engine).hexdigest()]}}).encode())

    def put(self, name: str, content: bytes):
        (self.app / name).parent.mkdir(parents=True, exist_ok=True)
        (self.app / name).write_bytes(content)

    def bad(self) -> list:
        check = no_traces_check.Check(Phone(self.app))
        with contextlib.redirect_stdout(io.StringIO()):
            check.look("test")
        return check.bad

    def assert_found(self, name: str):
        bad = self.bad()
        self.assertEqual(1, len(bad), bad)
        self.assertIn(f"./{name}", bad[0])

    def test_the_installed_engine_is_no_trace(self):
        self.assertEqual([], self.bad())

    def test_a_file_with_an_engine_files_name_elsewhere_is_searched(self):
        self.put("files/book.pyc", b" e2e4 ")
        self.assert_found("files/book.pyc")

    def test_another_file_beside_the_engine_is_searched(self):
        self.put(f"{ENGINE}/data/polyglot.pyc", b" e2e4 ")
        self.assert_found(f"{ENGINE}/data/polyglot.pyc")

    def test_an_engine_that_was_written_to_is_searched(self):
        self.put(f"{ENGINE}/engine.zip", self.engine + b" g1f3 ")
        self.assert_found(f"{ENGINE}/engine.zip")

    def test_an_engine_without_a_manifest_is_searched(self):
        (self.app / ENGINE / "manifest.json").unlink()
        self.assert_found(f"{ENGINE}/engine.zip")

    def test_an_engine_zip_somewhere_else_is_searched(self):
        self.put("cache/engine.zip", self.engine)
        self.put("cache/manifest.json", (self.app / ENGINE / "manifest.json").read_bytes())
        self.assert_found("cache/engine.zip")


if __name__ == "__main__":
    unittest.main()
