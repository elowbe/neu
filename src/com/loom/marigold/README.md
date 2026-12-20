# Marigold depth nodes

Two independently discoverable Neu/Loom nodes:

- `MarigoldDepthV11Node`: `prs-eth/marigold-depth-v1-1`, through the official Diffusers pipeline. Supports CUDA, Apple Silicon MPS, and CPU.
- `MarigoldDepthV2Node`: the official `huawei-bayerlab/marigold-v2-0` **depth/Log-stage2** checkpoint, including its fine-tuned VAE decoder and Qwen-Image-Edit-2509 transformer adapters. Uses the upstream single-step graph and 4-bit transformer loader.

V2 currently requires **Linux and a CUDA GPU with BF16 support**. Upstream reports approximately 17 GB GPU memory at 1024 × 1024 and 29 GB at 2048 × 2048. Chunking limits video buffering; it cannot make the model itself fit into insufficient GPU memory. The node reports unsupported platforms before installation. There is no automatic substitution of another model.

## Inputs

Connect the source to the single **`media`** terminal. Its type is detected automatically:

| Media value | Detected input |
| --- | --- |
| `BufferedImage` | Single image |
| `List<BufferedImage>` | Ordered image batch |
| JInteractive `Video` | Streamed video, including trims/resizing |
| `String`, `File`, or `Path` | Image/video file or directory of images |

The former `image`, `images`, `video`, and `input-path` source terminals are replaced by `media`; reconnect existing source wires to it.

Image directories use natural filename ordering (`frame2` before `frame10`) and include only their immediate image files. Image batches can contain different dimensions; those produce depth images but no combined video. EXIF image orientation is applied before inference.

| Common control | Default | Meaning |
| --- | --- | --- |
| `processing-resolution` | 768 for 1.1; 1024 for V2 | Longest processing edge; 0 uses native resolution. For 1.1 use a multiple of 8; V2 rounds each dimension up to a multiple of 16. Outputs return to source dimensions. |
| `seed` | 2025 | Reproducible noise initialization; independent of chunk boundaries |
| `fps` | 24 | FPS for image batches; video files use their source FPS |
| `ram-fraction` | 0.25 | Fraction of currently available RAM used when budgeting decoded chunks |
| `max-chunk-frames` | 32 | Upper limit; automatic sizing can select fewer frames |
| `invert-depth` | true | White means near in PNG/video outputs, matching Loom depth-effect conventions |
| `output-dir` | App data `data/marigold` | Parent for a unique result directory per execution |
| `python-command` | `python3` / Windows `python` | Existing Python executable used only to bootstrap the private runtime |

1.1 also exposes `device` (`auto`, `cuda`, `mps`, `cpu`), `denoising-steps` (1), `ensemble-size` (1), `temporal-consistency` (true), and `temporal-reuse-weight` (0.1). Disable temporal consistency for batches of unrelated images.

## First execution

The selected `python-command` needs a working Python 3.9+ and internet access. It does not require system `pip`, `ensurepip`, or the Linux `python3-venv` package. The installer downloads a checksum-verified native uv executable into its private installer directory, downloads Python 3.10 when necessary, and installs each model's dependencies into a **separate environment** under the app data directory's `models/marigold/`. It does not install into the user's global Python or existing AI environments.

Dependencies are versioned, installation is locked across concurrent processes, and a success marker is written atomically only after `uv pip check` passes. Failed or interrupted installation can be retried by running the node again, including a partial installer environment missing pip. First inference downloads weights to the shared Hugging Face cache beneath `marigold/huggingface` in Model Storage (app data's `models/` unless Settings points it at another folder or drive, which must then be connected); Torch's cache follows Model Storage the same way. Subsequent executions reuse cached dependencies and weights. V2 downloads only the required transformer, VAE, depth checkpoint, and precomputed depth prompt embeddings, excluding its unused 7B text encoder and training datasets. Initial downloads and V2 quantization can take several minutes and substantial disk space.

V2 source is pinned to commit `cc6a7031abcd59fd9e1ceff7fdd0d9687d389bc5`. Its upstream dependency constraints and CUDA 12.8 PyTorch wheels are used. A compatible NVIDIA driver is required. Progress appears on `status`; failures appear on the standard `error` output with a log path. Graph reset cancels the worker and its subprocesses.

## Temporal consistency and memory

1.1 implements the [official Diffusers latent-reuse recipe](https://huggingface.co/docs/diffusers/api/pipelines/marigold#frame-by-frame-video-processing-with-temporal-consistency): the first frame starts from a fixed random noise latent, then subsequent frames start from **0.9 × that same noise + 0.1 × the previous prediction's latent**. `temporal-reuse-weight` controls the latter coefficient. Each ensemble member keeps its corresponding latent. State lives across all chunks and resets at the start of a run or when input dimensions change. This improves temporal smoothness but does not provide geometric tracking or metric depth. V2 is processed frame by frame without claiming a temporal model.

Available RAM is measured with psutil and capped by Linux container memory limits. The chunk budget reserves room for image conversion, inference working arrays, and ensemble outputs; it is recalculated while filling each chunk. Inference processes one frame at a time, with 1.1 ensemble inference batch size fixed at one. Only the current decoded chunk and temporal latents remain resident. Low-memory CUDA runs of 1.1 enable CPU model offload; VAE slicing and tiling are enabled.

Input staging and all predictions are stored on disk. `depth-images` is an immutable, uncached list that decodes only the requested image. `depth-video` is file-backed. No code collects all video pixels, depth maps, or encoded video bytes in the Java heap. Callers can still allocate memory themselves by copying the entire output list. Disk usage grows with clip length; keep enough space for input staging, per-frame outputs, and the model cache.

## Outputs

- `depth-image`: a 16-bit grayscale image for a single-frame result.
- `depth-images`: an ordered, disk-backed list of 16-bit grayscale images for every result.
- `depth-video`: a file-backed `Video` for video inputs and uniform-size batches. It is a silent, lossless **16-bit FFV1 MKV**, including odd image dimensions.
- `depth-video-path`: path to that MKV, when produced.
- `depth-directory`: the run's unique directory.
- `processed-frames`: number of successfully processed frames; populated only after completion.

Each result directory contains `depth/00000000.png`, `raw/00000000.npy`, etc., plus a streaming `frames.jsonl` source/index mapping, `result.json`, and logs. `.npy` retains the uninverted float32 model prediction: relative depth in [0, 1] for 1.1; affine-invariant log depth for V2. V2 PNGs map its decoded [-1, 1] range to [0, 1]. No per-frame min/max normalization is added, which avoids introducing flicker. These are relative predictions, not distances in meters.

Results are retained for downstream nodes and user inspection; reruns create new directories. Incomplete runs never produce a completion manifest or successful node outputs. The Neu build packages the nodes and their Python workers together.

## Verification

The Java checks exercise node inputs, defaults, errors and lazy 16-bit outputs. Run them from the repository root.

```sh
mvn -Pextended-tests -Dtest=MarigoldNodesTest test
```

For the Python suite and the Java-to-Python media bridge, activate a Marigold 1.1 Python environment
with PyTorch, Diffusers, Transformers, NumPy, Pillow, OpenCV, psutil and imageio-ffmpeg.
The bridge test uses a POSIX executable script and a deterministic stand-in model.

```sh
python3 -B -m unittest discover -s test/marigold -v
mvn -Pextended-tests -Dtest=MarigoldNodesTest -Dmarigold.python="$(command -v python3)" test
```

The Python suite exercises chunking, latent reuse, a small randomly initialized Diffusers pipeline,
V2 processing, installation retries and lossless 16-bit video round trips. Verify production weights and
GPU inference separately on the target hardware.

Upstream references: [Marigold 1.1](https://github.com/prs-eth/Marigold), [Marigold V2](https://github.com/huawei-bayerlab/marigold-v2), and [Diffusers Marigold pipeline](https://huggingface.co/docs/diffusers/api/pipelines/marigold).
