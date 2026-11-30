import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

spec = importlib.util.spec_from_file_location("prepare_callai_tts", Path(__file__).with_name("prepare-callai-tts.py"))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class PrepareSpeechModelTest(unittest.TestCase):
    def fixture(self, root):
        cache = root / "cache"
        cache.mkdir()
        archive = cache / "model.apk"
        with zipfile.ZipFile(archive, "w") as bundle:
            bundle.writestr("assets/model.onnx", b"test-model")
        manifest = root / "manifest.json"
        data = {"archive": "model.apk", "sha256": module.sha256(archive), "version": "test", "entries": {"assets/model.onnx": "assets/model.onnx"}}
        manifest.write_text(json.dumps(data))
        return cache, archive, manifest, data

    def test_corrupted_cache_is_rejected_before_any_output(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cache, archive, manifest, _ = self.fixture(root)
            archive.write_bytes(b"tampered")
            with self.assertRaisesRegex(RuntimeError, "SHA-256 mismatch"):
                module.prepare(manifest, cache, root / "output", offline=True)
            self.assertFalse((root / "output").exists())

    def test_offline_build_never_attempts_network_when_cache_is_missing(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cache, archive, manifest, _ = self.fixture(root)
            archive.unlink()
            with patch.object(module.urllib.request, "urlopen") as network:
                with self.assertRaisesRegex(RuntimeError, "Offline build needs"):
                    module.prepare(manifest, cache, root / "output", offline=True)
                network.assert_not_called()

    def test_output_path_cannot_escape_generated_directory(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cache, _, manifest, data = self.fixture(root)
            data["entries"] = {"assets/model.onnx": "../escape"}
            manifest.write_text(json.dumps(data))
            with self.assertRaisesRegex(RuntimeError, "Unsafe TTS output path"):
                module.prepare(manifest, cache, root / "output", offline=True)
            self.assertFalse((root / "escape").exists())


if __name__ == "__main__":
    unittest.main()
