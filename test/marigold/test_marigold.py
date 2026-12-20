"""Offline regression suite. Run with the Marigold 1.1 environment's Python."""
import json
import hashlib
import io
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
import zipfile
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "src/com/loom/marigold"))
import bootstrap
import worker
import numpy as np
from PIL import Image
import torch


def job(root, **changes):
    result = dict(version="1.1", runtime=str(root / "runtime"), input=str(root / "input"),
                  output=str(root / "output"), resolution=32, seed=2025, fps=12.5,
                  ram_fraction=0.25, max_chunk_frames=3, invert=True, device="cpu",
                  ensemble=1, steps=1, temporal=True, reuse_weight=0.1)
    result.update(changes)
    return result


class PixelModel:
    def __init__(self, options):
        pass

    def predict(self, frame, index):
        return frame[:, :, 0].astype(np.float32) / 255


class RecordingPipe:
    """Uses real Diffusers validation/preprocessing with cheap predictions."""
    def __init__(self):
        from diffusers.pipelines.marigold.marigold_image_processing import MarigoldImageProcessor
        self.image_processor = MarigoldImageProcessor(vae_scale_factor=8)
        self.vae_scale_factor = 8
        self.vae = SimpleNamespace(config=SimpleNamespace(latent_channels=4),
                                   enable_slicing=lambda: None, enable_tiling=lambda: None)
        self.calls = []

    def set_progress_bar_config(self, **kwargs): pass
    def to(self, device): return self

    def __call__(self, image, **kwargs):
        self.calls.append(kwargs)
        self.assertions(kwargs)
        latent = kwargs["latents"]
        if latent is None:
            latent = torch.zeros(1, 4, 4, 4)
        prediction = np.zeros((1, image.height, image.width, 1), dtype=np.float32)
        return SimpleNamespace(prediction=prediction, latent=latent + 2)

    @staticmethod
    def assertions(kwargs):
        assert not (kwargs["latents"] is not None and kwargs["generator"] is not None)
        assert kwargs["batch_size"] == 1


class MarigoldTests(unittest.TestCase):
    def test_ram_budget_and_order_when_available_ram_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            options = job(Path(directory), max_chunk_frames=4)
            frames = [(str(i), np.zeros((17, 29, 3), dtype=np.uint8)) for i in range(9)]
            memory = iter([32 * worker.GIB] * 4 + [100 * 1024 ** 2] * 30)
            chunks = list(worker.iter_chunks(frames, options, lambda: next(memory)))
            self.assertEqual([len(c) for c in chunks], [4, 1, 1, 1, 1, 1])
            self.assertEqual([name for c in chunks for name, _ in c], [str(i) for i in range(9)])
            self.assertEqual(worker.chunk_capacity(3840, 2160, 64 * 1024 ** 2, .25, 32, 768), 1)
            self.assertGreater(worker.chunk_capacity(3840, 2160, 32 * worker.GIB, .25, 32, 768), 1)

    def test_temporal_latents_survive_chunks_and_reset_on_size_change(self):
        pipe = RecordingPipe()
        options = job(Path("unused"), ensemble=3, max_chunk_frames=1)
        with patch("diffusers.MarigoldDepthPipeline.from_pretrained", return_value=pipe):
            model = worker.Marigold11(options)
        frame = np.zeros((17, 29, 3), dtype=np.uint8)
        common = None
        previous = None
        for chunk in worker.iter_chunks([(str(i), frame) for i in range(4)], options):
            for _, rgb in chunk:
                model.predict(rgb, len(pipe.calls))
                current = pipe.calls[-1]["latents"]
                if common is None:
                    common = current.clone()
                    self.assertEqual(tuple(current.shape), (3, 4, 3, 4))
                else:
                    torch.testing.assert_close(current, .9 * common + .1 * previous)
                previous = current + 2
        torch.testing.assert_close(model.common, common)
        model.predict(np.zeros((33, 17, 3), dtype=np.uint8), 4)
        self.assertEqual(tuple(pipe.calls[-1]["latents"].shape), (3, 4, 4, 2))
        torch.testing.assert_close(pipe.calls[-1]["latents"], model.common)

    def test_temporal_off_does_not_keep_latents(self):
        pipe = RecordingPipe()
        with patch("diffusers.MarigoldDepthPipeline.from_pretrained", return_value=pipe):
            model = worker.Marigold11(job(Path("unused"), temporal=False))
        model.predict(np.zeros((16, 16, 3), dtype=np.uint8), 0)
        self.assertIsNone(model.previous)
        self.assertIsNone(pipe.calls[0]["latents"])
        self.assertIsNotNone(pipe.calls[0]["generator"])
        self.assertFalse(pipe.calls[0]["output_latent"])

    def test_real_diffusers_pipeline_with_tiny_random_weights(self):
        # Exercises the actual denoising, VAE, latent validation and ensembling API,
        # without network downloads or multi-GB production weights.
        from diffusers import AutoencoderKL, DDIMScheduler, MarigoldDepthPipeline, UNet2DConditionModel
        from transformers import CLIPTextConfig, CLIPTextModel, CLIPTokenizer
        torch.set_num_threads(1)
        torch.manual_seed(3)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "vocab.json").write_text(json.dumps({"<|startoftext|>": 0, "<|endoftext|>": 1}))
            (root / "merges.txt").write_text("#version: 0.2\n")
            tokenizer = CLIPTokenizer.from_pretrained(root, local_files_only=True, model_max_length=4)
            text_encoder = CLIPTextModel(CLIPTextConfig(vocab_size=2, hidden_size=16,
                intermediate_size=32, num_hidden_layers=1, num_attention_heads=2, max_position_embeddings=4))
            vae = AutoencoderKL(block_out_channels=(16, 16, 16, 16), norm_num_groups=8,
                down_block_types=("DownEncoderBlock2D",) * 4, up_block_types=("UpDecoderBlock2D",) * 4)
            unet = UNet2DConditionModel(sample_size=4, in_channels=8, out_channels=4,
                block_out_channels=(16, 32), layers_per_block=1, norm_num_groups=8,
                down_block_types=("DownBlock2D", "CrossAttnDownBlock2D"),
                up_block_types=("CrossAttnUpBlock2D", "UpBlock2D"), cross_attention_dim=16, attention_head_dim=4)
            pipe = MarigoldDepthPipeline(unet, vae, DDIMScheduler(timestep_spacing="trailing", prediction_type="v_prediction"),
                text_encoder, tokenizer, prediction_type="depth", default_processing_resolution=32, default_denoising_steps=1)
            with patch.object(MarigoldDepthPipeline, "from_pretrained", return_value=pipe):
                model = worker.Marigold11(job(root, ensemble=2))
            for index in range(2):
                result = model.predict(np.full((17, 29, 3), 60 + index, dtype=np.uint8), index)
                self.assertEqual(result.shape, (17, 29))
                self.assertTrue(np.isfinite(result).all())
                self.assertEqual(tuple(model.previous.shape), (2, 4, 3, 4))

    def test_streaming_batch_lossless_video_and_natural_order(self):
        import imageio_ffmpeg
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "input").mkdir()
            for name, value in [("frame10.png", 210), ("frame2.png", 100), ("frame1.png", 30)]:
                Image.fromarray(np.full((17, 29, 3), value, dtype=np.uint8)).save(root / "input" / name)
            result = worker.process(job(root), PixelModel, memory=lambda: 100 * 1024 ** 2)
            self.assertEqual(result["frames"], 3)
            records = [json.loads(line) for line in (root / "output/frames.jsonl").read_text().splitlines()]
            self.assertEqual([Path(r["source"]).name for r in records], ["frame1.png", "frame2.png", "frame10.png"])
            decoded = subprocess.check_output([imageio_ffmpeg.get_ffmpeg_exe(), "-v", "error", "-i", result["video"],
                "-f", "rawvideo", "-pix_fmt", "gray16le", "-"])
            video = np.frombuffer(decoded, dtype="<u2").reshape(3, 17, 29)
            for index, value in enumerate([30, 100, 210]):
                np.testing.assert_allclose(np.load(root / "output/raw" / f"{index:08d}.npy"), value / 255, atol=1e-7)
                with Image.open(root / "output/depth" / f"{index:08d}.png") as image:
                    np.testing.assert_array_equal(video[index], np.asarray(image))
            # Re-read an encoded video as an input, preserving fractional FPS and count.
            second = worker.process(job(root, input=result["video"], output=str(root / "roundtrip")), PixelModel)
            self.assertEqual(second["frames"], 3)
            self.assertAlmostEqual(second["fps"], 12.5)

    def test_mixed_sizes_single_image_and_invalid_input(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "input").mkdir()
            image = root / "input/a.png"
            Image.fromarray(np.zeros((11, 13, 3), dtype=np.uint8)).save(image)
            result = worker.process(job(root, input=str(image)), PixelModel)
            self.assertNotIn("video", result)
            Image.fromarray(np.zeros((13, 15, 3), dtype=np.uint8)).save(root / "input/b.png")
            result = worker.process(job(root), PixelModel)
            self.assertEqual(result["frames"], 2)
            self.assertNotIn("video", result)
            self.assertFalse(result["uniform_dimensions"])
            with self.assertRaises(ValueError):
                worker.process(job(root, input=str(root / "missing.mp4")), PixelModel)
            self.assertFalse((root / "output/result.json").exists())

    def test_v2_keeps_raw_log_depth_and_fixed_mapping(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "raw").mkdir()
            (root / "depth").mkdir()
            raw = np.array([[-1, -.5, 0, .5, 1]], dtype=np.float32)
            worker.save_depth(raw, root, 0, "2", False)
            worker.save_depth(raw[:, 1:4], root, 1, "2", False)
            np.testing.assert_array_equal(np.load(root / "raw/00000000.npy"), raw)
            with Image.open(root / "depth/00000000.png") as a, Image.open(root / "depth/00000001.png") as b:
                np.testing.assert_array_equal(np.asarray(a)[:, 1:4], np.asarray(b))
            with self.assertRaises(ValueError):
                worker.save_depth(np.array([[np.nan]]), root, 2, "2", False)

    def test_v2_adapter_preserves_shape_and_uses_official_channel_mean(self):
        model = worker.Marigold2.__new__(worker.Marigold2)
        model.job = job(Path("unused"), version="2", resolution=64)
        seen = []
        def graph(batch):
            seen.append(batch["rgb_norm"].shape)
            rgb = batch["rgb_norm"]
            batch["out"]["pixel_pred"] = torch.ones_like(rgb) * torch.tensor([-.9, .1, .8]).view(1, 3, 1, 1)
            return batch
        model.graph = graph
        autocast = torch.amp.autocast
        with patch("torch.amp.autocast", side_effect=lambda device, dtype: autocast("cpu", dtype=dtype)):
            prediction = model.predict(np.zeros((31, 53, 3), dtype=np.uint8), 0)
        self.assertEqual(prediction.shape, (31, 53))
        self.assertEqual(tuple(seen[0]), (1, 3, 48, 64))
        np.testing.assert_allclose(prediction, 0, atol=1e-7)
        with patch("platform.system", return_value="Darwin"):
            with self.assertRaisesRegex(RuntimeError, "Linux"):
                worker.Marigold2(model.job)

    def test_v2_autocasts_bfloat16_activations_with_float32_weights(self):
        # Reproduce the reported Qwen img_mod linear-layer failure with real tensors.
        linear = torch.nn.Linear(3, 3).float()
        activation = torch.ones(1, 3, dtype=torch.bfloat16)
        with self.assertRaisesRegex(RuntimeError, "same dtype"):
            linear(activation)
        model = worker.Marigold2.__new__(worker.Marigold2)
        model.job = job(Path("unused"), version="2", resolution=32)
        def graph(batch):
            self.assertTrue(torch.is_inference_mode_enabled())
            rgb = batch["rgb_norm"].permute(0, 2, 3, 1).to(torch.bfloat16)
            batch["out"]["pixel_pred"] = linear(rgb).permute(0, 3, 1, 2)
            return batch
        model.graph = graph
        autocast = torch.amp.autocast
        # Run the real mixed-dtype operation on CPU where CUDA is unavailable,
        # while checking that production explicitly requests CUDA BF16 autocast.
        with patch("torch.amp.autocast", side_effect=lambda device, dtype: autocast("cpu", dtype=dtype)) as context:
            for index in range(2):
                depth = model.predict(np.full((17, 29, 3), 100, dtype=np.uint8), index)
                self.assertEqual(depth.shape, (17, 29))
                self.assertEqual(depth.dtype, np.float32)
                self.assertTrue(np.isfinite(depth).all())
            self.assertEqual(context.call_count, 2)
            context.assert_called_with("cuda", dtype=torch.bfloat16)
        self.assertEqual(linear.weight.dtype, torch.float32)

    def test_setup_failure_leaves_no_success_marker_and_can_retry(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory) / "Application Support" / "Marigold Runtime"
            root.mkdir(parents=True)
            for name in ["installer", "v1.1"]:
                bootstrap.executable(root / name).parent.mkdir(parents=True)
                bootstrap.executable(root / name).touch()
            bootstrap.executable(root / "installer", "uv").touch()
            with patch.object(bootstrap, "run", side_effect=RuntimeError("install failed")):
                with self.assertRaises(RuntimeError):
                    bootstrap.ensure_environment(root, "1.1")
            self.assertFalse((root / "v1.1/neu-setup.json").exists())
            with patch.object(bootstrap, "run") as run:
                bootstrap.ensure_environment(root, "1.1")
                self.assertTrue((root / "v1.1/neu-setup.json").exists())
                installs = [call for call in run.call_args_list if "--constraint" in call.args[0]]
                self.assertEqual(len(installs), 3)
                for call in installs:
                    command = call.args[0]
                    self.assertEqual(command[command.index("--constraint") + 1], "torch-1.1.txt")
                    self.assertEqual(call.kwargs["cwd"], root)
                self.assertFalse(any(call.args[0][1:3] == ["-m", "pip"] for call in run.call_args_list))
                self.assertTrue(any(call.args[0][1:3] == ["pip", "check"] for call in run.call_args_list))
                run.reset_mock()
                bootstrap.ensure_environment(root, "1.1")
                run.assert_not_called()

    def test_uv_download_recovers_partial_bootstrap_without_pip(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory) / "Application Support"
            uv = bootstrap.executable(root / "installer", "uv")
            uv.parent.mkdir(parents=True)
            # Simulate the Linux failure: an installer Python exists, but pip/uv do not.
            bootstrap.executable(root / "installer").touch()
            stream = io.BytesIO()
            with zipfile.ZipFile(stream, "w") as archive:
                archive.writestr("uv-test.data/scripts/" + uv.name, b"native uv executable")
            payload = stream.getvalue()
            release = {"urls": [{"filename": "uv-test-py3-none-manylinux2014_x86_64.whl",
                "url": "https://files.pythonhosted.org/test.whl", "digests": {"sha256": hashlib.sha256(payload).hexdigest()}}]}
            with patch.object(bootstrap, "uv_platform_tag", return_value="manylinux2014_x86_64"), \
                    patch.object(bootstrap.urllib.request, "urlopen", side_effect=[io.BytesIO(json.dumps(release).encode()), io.BytesIO(payload)]) as download, \
                    patch.object(bootstrap, "run") as run:
                self.assertEqual(bootstrap.ensure_uv(root), uv)
                self.assertEqual(uv.read_bytes(), b"native uv executable")
                run.assert_called_once()
                self.assertEqual(run.call_args.args[0][1:], ["--version"])
                bootstrap.ensure_uv(root)
                self.assertEqual(download.call_count, 2)

    def test_uv_platform_selection(self):
        for system, machine, libc, expected in [
            ("Linux", "x86_64", "glibc", "manylinux2014_x86_64"),
            ("Linux", "aarch64", "glibc", "manylinux2014_aarch64"),
            ("Linux", "x86_64", "musl", "musllinux_1_1_x86_64"),
            ("Darwin", "arm64", "", "macosx_11_0_arm64"),
            ("Windows", "AMD64", "", "win_amd64"),
        ]:
            with self.subTest(system=system, machine=machine, libc=libc), \
                    patch("platform.system", return_value=system), patch("platform.machine", return_value=machine), \
                    patch("platform.libc_ver", return_value=(libc, "")):
                self.assertEqual(bootstrap.uv_platform_tag(), expected)


if __name__ == "__main__":
    unittest.main()
