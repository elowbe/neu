"""Offline backend routing and first-run setup tests, without downloading weights."""
import importlib.util
from pathlib import Path
import sys
import tempfile
import types
import unittest
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[1] / "src/com/loom/systemone"


def load(name):
    spec = importlib.util.spec_from_file_location(name, ROOT / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


worker, bootstrap, lfm3 = load("worker"), load("bootstrap"), load("lfm3")


class SystemOneTests(unittest.TestCase):
    def test_old_system_python_discovers_supported_installation(self):
        with patch.object(bootstrap.sys, "version_info", (3, 9, 6)), \
                patch.object(bootstrap.sys, "executable", "/usr/bin/python3"), \
                patch.object(bootstrap, "python_candidates", return_value=iter([
                    "/usr/bin/python3", "/missing/python", "/custom/python3.11"])), \
                patch.object(bootstrap.subprocess, "run", side_effect=[
                    FileNotFoundError(), types.SimpleNamespace(stdout='["/custom/python3.11", [3, 11, 9]]')]) as run:
            self.assertEqual(bootstrap.setup_python(), "/custom/python3.11")
            self.assertEqual(run.call_count, 2)

    def test_explicit_supported_python_is_preserved(self):
        with patch.object(bootstrap.sys, "version_info", (3, 11, 9)), \
                patch.object(bootstrap.sys, "executable", "/custom/python3.11"), \
                patch.object(bootstrap, "python_candidates") as candidates:
            self.assertEqual(bootstrap.setup_python(), "/custom/python3.11")
            candidates.assert_not_called()

    def test_missing_supported_python_reports_actual_interpreter(self):
        with patch.object(bootstrap.sys, "version_info", (3, 9, 6)), \
                patch.object(bootstrap.sys, "executable", "/usr/bin/python3"), \
                patch.object(bootstrap, "python_candidates", return_value=iter([])):
            with self.assertRaisesRegex(RuntimeError, r"/usr/bin/python3.*3.9.6"):
                bootstrap.setup_python()

    def test_laya_checkpoint_and_questions(self):
        agent = Mock()
        agent.predict.return_value = {"answers": {"urgent": {"noul": .9}}}
        laya = types.SimpleNamespace(load=Mock(return_value=agent))
        job = dict(backend="laya", checkpoint="multilingual", state={"body": "help"},
                   questions={"urgent": {"type": "noul", "instructions": "Urgent?"}}, device="cpu")
        with patch.dict(sys.modules, laya=laya), patch.object(worker, "choose_device", return_value="cpu"):
            self.assertEqual(worker.predict(job), agent.predict.return_value)
        laya.load.assert_called_once_with("convaiinnovations/laya", device="cpu", subfolder="multilingual")
        agent.predict.assert_called_once_with(job["state"], job["questions"])

    def test_serve_keeps_laya_loaded_until_checkpoint_changes(self):
        agent = Mock()
        agent.predict.return_value = {"answers": {"urgent": {"noul": .9}}}
        laya = types.SimpleNamespace(load=Mock(return_value=agent))
        with tempfile.TemporaryDirectory() as directory, patch.dict(sys.modules, laya=laya), \
                patch.object(worker, "choose_device", return_value="cpu"):
            lines = []
            for i, checkpoint in enumerate(["english", "english", "multilingual", "bad"]):
                request, output = Path(directory, f"r{i}.json"), Path(directory, f"o{i}.json")
                job = dict(backend="laya" if checkpoint != "bad" else "nope", checkpoint=checkpoint,
                           state="help", questions={}, device="cpu")
                request.write_text(worker.json.dumps(job))
                lines.append(worker.json.dumps({"request": str(request), "output": str(output)}) + "\n")
            printed = []
            with patch.object(worker.sys, "stdin", lines), \
                    patch("builtins.print", side_effect=lambda *a, **k: printed.append(" ".join(map(str, a)))), \
                    patch("traceback.print_exc"):
                worker.serve()
            self.assertEqual(laya.load.call_count, 2)
            self.assertEqual([p for p in printed if p.startswith("NEU_") and not p.startswith("NEU_PROGRESS")],
                             ["NEU_DONE"] * 3 + ['NEU_FAILED "ValueError: Unknown backend"'])
            self.assertEqual(worker.json.loads(Path(directory, "o1.json").read_text()), agent.predict.return_value)

    def test_d1_model_dtype_and_images(self):
        model = Mock()
        model.to.return_value = model
        model.system_one.return_value = {"answers": {"cats": {"choice": "two"}}}
        auto = Mock(from_pretrained=Mock(return_value=model))
        torch = types.SimpleNamespace(float32="f32", float16="f16", bfloat16="bf16")
        opened = Mock()
        pil = types.SimpleNamespace(Image=types.SimpleNamespace(open=Mock(return_value=opened)))
        job = dict(backend="d1", model="d1-omni-600M", state=None, images=["cats.png"],
                   questions={"cats": {"type": "choice"}}, device="auto")
        with patch.dict(sys.modules, torch=torch, transformers=types.SimpleNamespace(AutoModel=auto), PIL=pil), \
                patch.object(worker, "choose_device", return_value="mps"):
            cache = {}
            self.assertEqual(worker.predict(job, cache), model.system_one.return_value)
            worker.predict(dict(job, state="hello", images=[]), cache)
        auto.from_pretrained.assert_called_once_with("LiquidAI/d1-omni-600M", revision=worker.D1_MODELS["d1-omni-600M"][0],
                                                     trust_remote_code=True, dtype="f16")
        model.to.assert_called_once_with("mps")
        pil.Image.open.assert_called_once_with("cats.png")
        model.system_one.assert_any_call(None, job["questions"], images=[opened.convert.return_value])
        model.system_one.assert_called_with("hello", job["questions"], images=None)

    def test_lfm3_d1_models_read_media(self):
        model = Mock()
        model.to.return_value = model
        auto = Mock(from_pretrained=Mock(return_value=model))
        torch = types.SimpleNamespace(float32="f32", float16="f16", bfloat16="bf16")
        job = dict(backend="d1", model="d1-Omni-2B", state=None, audio=["call.wav"], questions={"q": {}}, device="auto")
        with patch.dict(sys.modules, torch=torch, transformers=types.SimpleNamespace(AutoModel=auto)), \
                patch.object(worker, "choose_device", return_value="mps"):
            worker.predict(job)
        auto.from_pretrained.assert_called_once_with("LiquidAI/d1-Omni-2B", revision=worker.D1_MODELS["d1-Omni-2B"][0],
                                                     trust_remote_code=True, dtype="bf16")
        model.system_one.assert_called_once_with(None, job["questions"], media=[{"type": "audio", "path": "call.wav"}])

    def test_lfm3_audio_selects_output_by_prefill(self):
        speak = dict(model="LFM3-Audio-2B", output="speech", system="Perform TTS", max_tokens=9,
                     content=[dict(type="text", text="hi")])
        self.assertEqual(lfm3.conversation(speak), [
            dict(role="system", content="Perform TTS"), dict(role="user", content="hi"),
            dict(role="assistant", content="<|audio_start|>")])
        options = lfm3.template_options(speak)
        self.assertTrue(options["continue_final_message"])
        self.assertNotIn("add_generation_prompt", options)
        self.assertEqual(lfm3.generation_options(speak)["audio_top_k"], 128)
        transcribe = dict(speak, output="text", content=[dict(type="audio", audio="a.wav")])
        self.assertTrue(lfm3.template_options(transcribe)["add_generation_prompt"])
        self.assertEqual(lfm3.conversation(transcribe)[-1]["role"], "user")
        self.assertTrue(lfm3.generation_options(transcribe)["suppress_audio_out"])
        self.assertEqual(lfm3.conversation(dict(transcribe, thinking=False))[-1]["content"], "<think></think>")

    def test_lfm3_omni_selects_output_by_generation_mode(self):
        job = dict(model="LFM3-Omni-2B", output="interleaved", max_tokens=9, video_audio=True,
                   content=[dict(type="video", video="v.mp4"), dict(type="text", text="what?")])
        self.assertEqual(len(lfm3.conversation(job)), 1)
        options = lfm3.generation_options(job)
        self.assertEqual((options["generation_mode"], options["audio_temperature"]), ("interleaved", .4))
        template = lfm3.template_options(job)
        self.assertTrue(template["load_audio_from_video"])
        self.assertEqual(template["processor_kwargs"], {"use_audio_in_video": True})
        self.assertNotIn("audio_temperature", lfm3.generation_options(dict(job, output="text")))

    def test_lfm3_text_sampling_and_reasoning(self):
        job = dict(model="LFM3-1.7B", output="text", max_tokens=9, thinking=False, temperature=.1,
                   top_k=50, repetition_penalty=1.1)
        self.assertFalse(lfm3.template_options(job)["enable_thinking"])
        self.assertTrue(lfm3.generation_options(job)["do_sample"])
        self.assertFalse(lfm3.generation_options(dict(job, temperature=0))["do_sample"])
        self.assertEqual(lfm3.split_reasoning("<think>a</think>\n\nb"), ("b", "a"))
        self.assertEqual(lfm3.split_reasoning("<think></think>b"), ("b", ""))
        self.assertEqual(lfm3.split_reasoning(" plain "), ("plain", ""))

    def test_lfm3_finetune_jobs_route_to_training(self):
        train = Mock(return_value={"adapter": "/out"})
        job = dict(backend="lfm3", task="finetune", device="cpu", data="train.jsonl", output="/out")
        with patch.dict(sys.modules, lfm3_finetune=types.SimpleNamespace(train=train)), \
                patch.object(worker, "choose_device", return_value="cpu"):
            self.assertEqual(worker.predict(job), {"adapter": "/out"})
        train.assert_called_once_with(job, "cpu")

    def test_lfm3_text_on_apple_silicon_uses_mlx(self):
        fake = types.SimpleNamespace(available=lambda: True)
        with patch.dict(sys.modules, lfm3_mlx=fake):
            self.assertTrue(lfm3.use_mlx(dict(model="LFM3-1.7B"), "mps"))
            self.assertFalse(lfm3.use_mlx(dict(model="LFM3-1.7B"), "cpu"), "cpu keeps PyTorch")
            self.assertFalse(lfm3.use_mlx(dict(model="LFM3-VL-2B"), "mps"), "only text models are ported")
        with patch.dict(sys.modules, lfm3_mlx=types.SimpleNamespace(available=lambda: False)):
            self.assertFalse(lfm3.use_mlx(dict(model="LFM3-1.7B"), "mps"), "no MLX: PyTorch")

    @unittest.skipUnless(importlib.util.find_spec("mlx") and importlib.util.find_spec("mlx_lm"), "needs MLX")
    def test_lfm3_mlx_prompt_store_reuses_exact_prefixes(self):
        store = load("lfm3_mlx").PromptStore(systems=1, recent=2)
        store.save("system", [1, 2], ["system state"])
        store.save("recent", [1, 2, 3, 4], ["step 1"])
        self.assertEqual(store.nearest([1, 2, 3, 4, 5]), (["step 1"], 4))
        self.assertEqual(store.nearest([1, 2, 9]), (["system state"], 2), "a different conversation keeps the system state")
        self.assertEqual(store.nearest([7, 8]), (None, 0))
        store.save("recent", [1, 2, 5], ["b"])
        store.save("recent", [1, 2, 6], ["c"])
        self.assertEqual(store.nearest([1, 2, 3, 4, 5])[1], 2, "only the two newest conversation states are kept")

    def test_lfm3_adapter_kind(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            self.assertIsNone(lfm3.adapter_kind(None))
            with self.assertRaisesRegex(ValueError, "adapter must be"):
                lfm3.adapter_kind(directory)
            (path / "config.json").write_text("{}")
            self.assertEqual(lfm3.adapter_kind(directory), "full")
            # A LoRA run's directory may also hold a config; the adapter wins.
            (path / "adapter_config.json").write_text("{}")
            self.assertEqual(lfm3.adapter_kind(directory), "lora")

    def test_clm_downloads_heads_and_uses_local_encoder(self):
        download, engine, embedder = Mock(return_value="cached-head.pt"), Mock(), Mock()
        job = dict(backend="clm", device="cpu", state="hello", questions={"x": {}}, max_tokens=2048, batch_size=1)
        with patch.dict(sys.modules, huggingface_hub=types.SimpleNamespace(hf_hub_download=download),
                        clm=types.SimpleNamespace(Engine=engine)), \
                patch.object(worker, "choose_device", return_value="cpu"), \
                patch.object(worker, "LocalQwenEmbedder", return_value=embedder) as encoder:
            worker.predict(job)
        download.assert_called_once_with("Contrastive-LM/CLM-v0.1-8B", "CLM_v0.1-8B.pt")
        encoder.assert_called_once_with("cpu", 2048, 1)
        engine.assert_called_once_with(embedder=embedder, checkpoint="cached-head.pt", device="cpu", action_cache=0)
        engine.return_value.answer.assert_called_once_with("hello", job["questions"])

    def test_setup_cached_and_failed_install_retries(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            def run(command, **kwargs):
                if "venv" in command:
                    python = root / "clm-venv/bin/python"
                    python.parent.mkdir(parents=True)
                    python.touch()
            with patch.object(bootstrap.subprocess, "run", side_effect=run) as calls:
                bootstrap.prepare(root, "clm")
                first = calls.call_count
                bootstrap.prepare(root, "clm")
                self.assertEqual(calls.call_count, first)
                self.assertTrue(any("--no-deps" in c.args[0] for c in calls.call_args_list))
            (root / "clm-venv/neu-ready.json").unlink()
            with patch.object(bootstrap.subprocess, "run", side_effect=RuntimeError("offline")):
                with self.assertRaises(RuntimeError):
                    bootstrap.prepare(root, "clm")
            self.assertFalse((root / "clm-venv/neu-ready.json").exists())
            with patch.object(bootstrap.subprocess, "run", side_effect=run):
                bootstrap.prepare(root, "clm")
            self.assertTrue((root / "clm-venv/neu-ready.json").exists())


if __name__ == "__main__":
    unittest.main()
