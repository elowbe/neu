"""Streaming adapters for the official Marigold backends; one loaded model per run."""
import gc
import json
import math
import os
from pathlib import Path
import platform
import re
import subprocess
import sys

from bootstrap import V2_REVISION, progress

GIB = 1024 ** 3
IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".webp", ".bmp", ".tif", ".tiff"}
VIDEO_EXTENSIONS = {".mp4", ".mkv", ".mov", ".avi", ".webm", ".m4v", ".mpeg", ".mpg"}


def available_ram():
    import psutil
    available = psutil.virtual_memory().available
    # Containers may report the host's memory through psutil.
    for limit_path, used_path in [
        ("/sys/fs/cgroup/memory.max", "/sys/fs/cgroup/memory.current"),
        ("/sys/fs/cgroup/memory/memory.limit_in_bytes", "/sys/fs/cgroup/memory/memory.usage_in_bytes"),
    ]:
        try:
            limit, used = int(Path(limit_path).read_text()), int(Path(used_path).read_text())
            available = min(available, max(0, limit - used))
        except (OSError, ValueError):
            pass
    return available


def chunk_capacity(width, height, available, fraction, maximum, resolution, ensemble=1):
    """Conservative decoded-buffer budget, rechecked while filling every chunk.

    Inference itself is sequential (also across ensemble members). Reserve working
    memory for the current frame; a chunk never means a GPU batch of this size.
    """
    if width < 1 or height < 1:
        raise ValueError("Invalid image dimensions")
    edge = resolution or max(width, height)
    scale = edge / max(width, height)
    processing_pixels = max(1, math.ceil(width * scale)) * max(1, math.ceil(height * scale))
    working = max(256 * 1024 ** 2, width * height * 24 + processing_pixels * (64 + ensemble * 4))
    budget = max(0, available * fraction - working)
    # Allow for RGB conversion/copies as well as the decoded uint8 buffer.
    frame_bytes = width * height * 12
    return max(1, min(maximum, int(budget // frame_bytes)))


def natural_key(path):
    return [int(part) if part.isdigit() else part.lower() for part in re.split(r"(\d+)", str(path))]


class FrameSource:
    def __init__(self, path, fps):
        self.path = Path(path)
        self.fps = fps
        self.video = self.path.suffix.lower() in VIDEO_EXTENSIONS and self.path.is_file()
        self.capture = None
        if self.video:
            import cv2
            self.capture = cv2.VideoCapture(str(self.path))
            if not self.capture.isOpened():
                self.close()
                raise ValueError("Cannot decode video: " + str(self.path))
            source_fps = self.capture.get(cv2.CAP_PROP_FPS)
            if math.isfinite(source_fps) and source_fps > 0:
                self.fps = source_fps
            self.paths = None
        elif self.path.is_dir():
            self.paths = sorted((p for p in self.path.iterdir() if p.is_file()
                                 and p.suffix.lower() in IMAGE_EXTENSIONS), key=natural_key)
            if not self.paths:
                raise ValueError("No supported images in " + str(self.path))
        elif self.path.is_file() and self.path.suffix.lower() in IMAGE_EXTENSIONS:
            self.paths = [self.path]
        else:
            raise ValueError("Input must be an image, video, or directory of images")

    def __iter__(self):
        import numpy as np
        if self.video:
            import cv2
            index = 0
            while True:
                ok, bgr = self.capture.read()
                if not ok:
                    break
                yield str(self.path) + "#" + str(index), cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)
                index += 1
        else:
            from PIL import Image, ImageOps
            for path in self.paths:
                with Image.open(path) as image:
                    yield str(path), np.array(ImageOps.exif_transpose(image).convert("RGB"))

    def close(self):
        if self.capture is not None:
            self.capture.release()
            self.capture = None


def iter_chunks(source, job, memory=available_ram):
    iterator = iter(source)
    pending = None
    exhausted = False
    while not exhausted or pending is not None:
        chunk = []
        max_width = max_height = 1
        while True:
            if pending is None:
                try:
                    pending = next(iterator)
                except StopIteration:
                    exhausted = True
                    break
            _, frame = pending
            max_height = max(max_height, frame.shape[0])
            max_width = max(max_width, frame.shape[1])
            capacity = chunk_capacity(max_width, max_height, memory(), job["ram_fraction"],
                                      job["max_chunk_frames"], job["resolution"], job.get("ensemble", 1))
            if chunk and len(chunk) >= capacity:
                break
            chunk.append(pending)
            pending = None
            if len(chunk) >= capacity:
                break
        if chunk:
            yield chunk


class Marigold11:
    def __init__(self, job):
        import torch
        from diffusers import MarigoldDepthPipeline
        self.job = job
        device = job.get("device", "auto")
        if device == "auto":
            device = "cuda" if torch.cuda.is_available() else "mps" if torch.backends.mps.is_available() else "cpu"
        if device == "cuda" and not torch.cuda.is_available():
            raise RuntimeError("CUDA was selected but is unavailable")
        if device == "mps" and not torch.backends.mps.is_available():
            raise RuntimeError("MPS was selected but is unavailable")
        self.device = device
        self.dtype = torch.float32 if device == "cpu" else torch.float16
        progress("Downloading/loading prs-eth/marigold-depth-v1-1 on " + device)
        options = {"torch_dtype": self.dtype, "use_safetensors": True}
        if self.dtype == torch.float16:
            options["variant"] = "fp16"
        self.pipe = MarigoldDepthPipeline.from_pretrained("prs-eth/marigold-depth-v1-1", **options)
        self.pipe.set_progress_bar_config(disable=True)
        self.pipe.vae.enable_slicing()
        self.pipe.vae.enable_tiling()
        if device == "cuda" and torch.cuda.mem_get_info()[0] < 6 * GIB:
            self.pipe.enable_model_cpu_offload()
        else:
            self.pipe.to(device)
        self.generator = torch.Generator(device="cpu").manual_seed(job["seed"])
        self.common = self.previous = self.shape = None

    def predict(self, frame, index):
        import torch
        from PIL import Image
        image = Image.fromarray(frame)
        latents = None
        if self.job["temporal"]:
            # Use the pipeline's exact resize and padding rules, including odd dimensions.
            if self.shape != frame.shape[:2]:
                processed, _, _ = self.pipe.image_processor.preprocess(
                    image, processing_resolution=self.job["resolution"])
                factor = self.pipe.vae_scale_factor
                latent_shape = (self.job["ensemble"], self.pipe.vae.config.latent_channels,
                                processed.shape[-2] // factor, processed.shape[-1] // factor)
                del processed
                self.common = torch.randn(latent_shape, generator=self.generator,
                                          dtype=self.dtype).to(self.device)
                self.previous = None
                self.shape = frame.shape[:2]
            # Official Diffusers recipe: fixed initial noise plus previous prediction.
            # Never replace common with the last prediction or reset at chunk boundaries.
            latents = self.common.clone() if self.previous is None else (
                (1 - self.job["reuse_weight"]) * self.common + self.job["reuse_weight"] * self.previous)
        with torch.inference_mode():
            result = self.pipe(image, processing_resolution=self.job["resolution"],
                               num_inference_steps=self.job["steps"], ensemble_size=self.job["ensemble"],
                               batch_size=1, match_input_resolution=True,
                               generator=self.generator if latents is None else None,
                               latents=latents, output_latent=self.job["temporal"], output_type="np")
        if self.job["temporal"]:
            self.previous = result.latent.detach()
        return result.prediction[0, :, :, 0]


class Marigold2:
    def __init__(self, job):
        import torch
        if platform.system() != "Linux" or not torch.cuda.is_available():
            raise RuntimeError("Official Marigold V2 requires Linux and an NVIDIA CUDA GPU")
        if not torch.cuda.is_bf16_supported():
            raise RuntimeError("Official Marigold V2 requires BF16 support on the CUDA GPU")
        from huggingface_hub import snapshot_download
        from omegaconf import OmegaConf
        from accelerate import Accelerator
        from marigoldv2.core.registry import REGISTRY
        from marigoldv2.core.builder import build_transforms, register_experiment_modules
        from marigoldv2.script.train.util import make_load_trainables_hook
        from marigoldv2.network.change_network_mode import set_to_eval

        root = Path(job["runtime"])
        progress("Downloading/loading Marigold V2 Log-stage2 and Qwen backbone (first load quantizes the transformer)")
        # The official inference graph does not use the 7B text encoder.
        qwen = snapshot_download("Qwen/Qwen-Image-Edit-2509",
                                 allow_patterns=["transformer/*", "vae/*", "model_index.json"])
        checkpoint = snapshot_download("huawei-bayerlab/marigold-v2-0", allow_patterns=[
            "depth/Log-stage2/*", "qwen_text_embeddings/qwen_edit_2509_qwen_depth_realimg512*"])
        repo = root / ("marigold-v2-" + V2_REVISION)
        # This config contains the same frozen component and single-step graph settings
        # used by scripts/infer.py. Dataset/evaluation plumbing is unnecessary here.
        cfg = OmegaConf.load(repo / "evaluation/config/inference_depth.yaml")
        cfg.paths = {"ckpt_qwen_image_edit": qwen, "embed_dir": str(Path(checkpoint) / "qwen_text_embeddings")}
        cfg.device = "cuda"
        accelerator = Accelerator(mixed_precision="bf16")
        REGISTRY["accelerator"] = accelerator
        REGISTRY["cfg"] = cfg
        register_experiment_modules(cfg)
        build_transforms(cfg.network_components, registry_category="network_components")({})
        self.graph = build_transforms(cfg.network_graph, registry_category="network_graph")
        REGISTRY["built_network_graphs"] = {"train": self.graph}
        trainables = Path(checkpoint) / "depth/Log-stage2"
        if not (trainables / "trainables.safetensors").is_file():
            raise FileNotFoundError("Missing Marigold V2 Log-stage2 checkpoint")
        # Log-stage2 includes the fine-tuned VAE decoder as well as DiT LoRA weights.
        make_load_trainables_hook(REGISTRY, accelerator, exclude_components=[])([], str(trainables))
        for module in REGISTRY["network_components"].values():
            if isinstance(module, torch.nn.Module):
                module.requires_grad_(False)
        set_to_eval()
        self.job = job

    def predict(self, frame, index):
        import numpy as np
        import torch
        import cv2
        from PIL import Image
        height, width = frame.shape[:2]
        scale = self.job["resolution"] / max(height, width) if self.job["resolution"] else 1
        size = (max(16, math.ceil(width * scale / 16) * 16),
                max(16, math.ceil(height * scale / 16) * 16))
        resized = np.array(Image.fromarray(frame).resize(size, Image.Resampling.LANCZOS))
        rgb = torch.from_numpy(resized).permute(2, 0, 1).unsqueeze(0).float() / 127.5 - 1
        torch.manual_seed((self.job["seed"] + index) % (2 ** 32))
        # Match upstream RunInference: the quantized loader leaves some ordinary
        # linear/LoRA weights in float32 while Qwen activations are bfloat16.
        # Autocast handles those operations without recasting the quantized model.
        with torch.inference_mode(), torch.amp.autocast("cuda", dtype=torch.bfloat16):
            batch = self.graph({"rgb_norm": rgb, "out": {}})
            # Same adapter as official FolderDepthPrediction: mean decoded RGB channels.
            depth = batch["out"]["pixel_pred"].mean(dim=1)[0].float().cpu().numpy()
        return cv2.resize(depth, (width, height), interpolation=cv2.INTER_LINEAR)


def save_depth(raw, output, index, version, invert):
    import numpy as np
    from PIL import Image
    raw = np.asarray(raw, dtype=np.float32)
    if raw.ndim != 2 or not np.isfinite(raw).all():
        raise ValueError("Model returned invalid/non-finite depth")
    stem = f"{index:08d}"
    np.save(output / "raw" / (stem + ".npy"), raw, allow_pickle=False)
    # Preserve a fixed mapping across the clip; per-frame min/max creates flicker.
    normalized = raw if version == "1.1" else (raw + 1) * 0.5
    normalized = np.clip(normalized, 0, 1)
    if invert:
        normalized = 1 - normalized
    Image.fromarray(np.rint(normalized * 65535).astype(np.uint16)).save(output / "depth" / (stem + ".png"))


def encode_video(output, count, size, fps):
    import imageio_ffmpeg
    import numpy as np
    from PIL import Image
    path = output / "depth.mkv"
    # FFV1 keeps all 16 bits, supports odd image dimensions, and encodes incrementally.
    command = [imageio_ffmpeg.get_ffmpeg_exe(), "-hide_banner", "-loglevel", "error", "-y",
               "-f", "rawvideo", "-pix_fmt", "gray16le", "-s", f"{size[0]}x{size[1]}",
               "-r", str(fps), "-i", "pipe:0", "-an", "-c:v", "ffv1", "-pix_fmt", "gray16le", str(path)]
    log_path = output / "encoder.log"
    with log_path.open("wb") as log:
        encoder = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=log)
        try:
            with encoder.stdin:
                for index in range(count):
                    with Image.open(output / "depth" / f"{index:08d}.png") as image:
                        encoder.stdin.write(np.asarray(image, dtype="<u2").tobytes())
            if encoder.wait(timeout=60) != 0:
                raise RuntimeError("Depth video encoding failed; see " + str(log_path))
        finally:
            if encoder.poll() is None:
                encoder.kill()
            encoder.wait()
    if not path.is_file() or path.stat().st_size == 0:
        raise RuntimeError("Depth video encoding failed")
    return str(path)


def process(job, model_factory=None, memory=available_ram):
    output = Path(job["output"])
    (output / "depth").mkdir(parents=True, exist_ok=True)
    (output / "raw").mkdir(exist_ok=True)
    # Never leave a previous completion marker after a failed rerun.
    (output / "result.json").unlink(missing_ok=True)
    source = FrameSource(job["input"], job["fps"])
    count = 0
    size = None
    uniform = True
    try:
        factory = model_factory or (Marigold11 if job["version"] == "1.1" else Marigold2)
        model = factory(job)
        with (output / "frames.jsonl").open("w") as manifest:
            for chunk in iter_chunks(source, job, memory):
                progress(f"Processing frames {count + 1}–{count + len(chunk)} (RAM chunk: {len(chunk)})")
                for offset in range(len(chunk)):
                    name, frame = chunk[offset]
                    shape = (frame.shape[1], frame.shape[0])
                    size = shape if size is None else size
                    uniform = uniform and shape == size
                    raw = model.predict(frame, count)
                    if raw.shape != frame.shape[:2]:
                        raise ValueError("Depth dimensions do not match the source frame")
                    save_depth(raw, output, count, job["version"], job["invert"])
                    manifest.write(json.dumps({"index": count, "source": name, "width": shape[0], "height": shape[1]}) + "\n")
                    manifest.flush()
                    count += 1
                    chunk[offset] = None  # Release consumed frames before the next inference.
                    del raw, frame
                chunk.clear()
                gc.collect()
        del model
        gc.collect()
        if count == 0:
            raise ValueError("Input contains no decodable frames")
        result = {"frames": count, "version": job["version"], "fps": source.fps,
                  "depth_encoding": "relative depth" if job["version"] == "1.1" else "affine-invariant log depth",
                  "png_white_is_near": job["invert"], "uniform_dimensions": uniform}
        if uniform and (source.video or job.get("video_input", False) or count > 1):
            progress("Writing lossless 16-bit depth video")
            result["video"] = encode_video(output, count, size, source.fps)
        temporary = output / "result.tmp"
        temporary.write_text(json.dumps(result, indent=2))
        temporary.replace(output / "result.json")
        progress(f"Completed {count} frames")
        return result
    finally:
        source.close()


if __name__ == "__main__":
    os.environ.setdefault("CUBLAS_WORKSPACE_CONFIG", ":4096:8")
    process(json.loads(Path(sys.argv[1]).read_text()))
