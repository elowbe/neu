# System One model nodes

`LayaNode`, `CLMNode`, and `D1Node` appear automatically in Neu's node picker after
building Neu. All evaluate typed questions about a state and return JSON answers.

## Inputs and outputs

| Port | Meaning |
| --- | --- |
| `state` | Text, JSON object, or conversation list; optional for d1 when `image(s)` is connected |
| `questions` | JSON object, Java Map, or JSON string with named questions (example below) |
| `device` | `auto` (CUDA, then MPS, then CPU), `cuda`, `mps`, or `cpu` |
| `python-command` | Python 3.10+ executable; defaults to `python3` (`python` on Windows) |
| `timeout-seconds` | Setup and inference deadline; default 7200 seconds |
| `result` | Full backend response, including answers and usage |
| `answers` | Answers keyed by question name, including probabilities |
| `status`, `error` | Progress and failure details; errors clear previous answers |

Laya's `checkpoint` selects `english` (default), `multilingual`, or
`typed-decisions` in `convaiinnovations/laya`. CLM uses the fixed
`Contrastive-LM/CLM-v0.1-8B` heads and `Qwen/Qwen3-8B` encoder. Its `max-tokens`
defaults to 2048 and `batch-size` to 1. CLM keeps the last `max-tokens` tokens of
each encoded text. Larger batches or contexts need more memory.

D1 runs Liquid AI's open d1 weights locally. Its `model` selects `d1-3B` (default,
about 6 GB of weights) or the smaller experimental `d1-omni-600M`. `image(s)` takes one
image or a list of images, read together with the state; with no state, the images
are the whole state. `noul` questions may add `criteria` with `true` and `false`
descriptions, `score` takes 2 to 10 levels, and `result` includes `usage`.

Example `state`: `We were charged twice. Please refund the duplicate today.`

Example `questions`:

```json
{
  "department": {
    "type": "choice",
    "instructions": "Which team should handle this?",
    "criteria": {"billing": "Invoices and refunds", "technical": "Bugs and outages"}
  },
  "urgency": {
    "type": "score",
    "instructions": "How urgent is this?",
    "criteria": ["Not urgent", "Soon", "Blocking"]
  },
  "refund": {"type": "noul", "instructions": "Is a refund requested?"}
}
```

`choice` returns a selected option and option probabilities. `score` returns an
expected level on the ordered rubric. `noul` returns P(true). These models do
not generate text. Probabilities refer to the supplied options.

## Automatic setup

On first execution, each backend gets a private Python environment under Neu's
application data directory, `models/system-one/{laya,clm,d1}-venv`. Dependencies
install automatically; model weights download to `models/system-one/huggingface`
and are reused on later runs. Setup locks prevent concurrent installs, and
interrupted installs retry on the next execution. Python itself must already be
installed with venv/ensurepip support. No manual model downloads or model server
are needed. Existing `HF_TOKEN` environment authentication is inherited.

If Neu starts with an older system Python, setup searches for Python 3.10+ on
PATH and, on macOS, in Python.org and Homebrew installation locations. This
handles desktop app launches that find Apple's Python 3.9 instead of the Python
installed for your terminal. To select a specific installation, run
`python3.11 -c 'import sys; print(sys.executable)'` in your terminal and paste the
printed absolute path into `python-command`.

Laya uses the official `laya==0.3.21` loader and inference API. CLM uses
`contrastive-lm==0.1.0`'s Engine with a local Transformers Qwen3 embedder: last
non-padding token pooling, L2 normalization, float32 vectors, and the trained
projection heads. Its package is installed without the vLLM dependency because
this node supplies its own encoder. Other engine dependencies install explicitly.
D1 calls `system_one` on the Transformers model from `LiquidAI/d1-3B` or
`LiquidAI/d1-omni-600M`. Both repositories ship their own model code, so the worker
loads them with `trust_remote_code` at pinned revisions; update `D1_MODELS` in
`worker.py` to move to a newer release. GPUs use the model cards' dtypes (bfloat16 for
d1-3B, float16 for d1-omni-600M) and CPU uses float32. The hosted d1 API and
d1-omni-600M's audio input are not exposed.

CLM's 8B encoder is large: weights alone require roughly 16 GB in GPU half
precision or 32 GB in CPU float32, plus inference and loading overhead. CPU
inference can be slow. By default each execution loads the model and releases its
process afterward; cached files persist, but loaded models are not kept between
runs. Resetting the graph terminates setup/inference subprocesses.

The `keep-loaded` checkbox on Laya and D1 (off by default) keeps the model in a
persistent worker process so later runs skip loading. Changing `checkpoint`, `model`,
or `device` swaps the loaded model. Unchecking the option, deleting the node, or closing Neu
unloads it. A worker whose parent dies also exits when its stdin closes. Resetting
the graph unloads only a model that is mid-run.

## LFM3 nodes

These nodes run Liquid AI's LFM3 release through Transformers, in the same private-environment
and `keep-loaded` setup as above. Their dependencies live in `models/system-one/lfm3-venv`
(d1 models use `d1-venv`), and each model is about 4 GB of weights.

| Node | Model | Input | Output |
| --- | --- | --- | --- |
| `LFM3TextNode` | `LFM3-1.7B` | Text | Text, reasoning |
| `LFM3VisionNode` | `LFM3-VL-2B` | Text, `image(s)`, `video` path | Text, reasoning |
| `LFM3AudioNode` | `LFM3-Audio-2B` | Text, `audio` path | Text, 24 kHz speech WAV |
| `LFM3OmniNode` | `LFM3-Omni-2B` | Text, `image(s)`, `audio` and `video` paths | Text, 24 kHz speech WAV |
| `LFM3D1Node` | `d1-2B` | `state`, `image(s)`, `questions` | Typed answers |
| `LFM3D1OmniNode` | `d1-Omni-2B` | `state`, `image(s)`, `audio`, `questions` | Typed answers |

`LFM3AudioNode` and `LFM3OmniNode` have a `mode`: `chat`, `transcribe`, `speak`, `voice-chat`
(text and speech together), or `translate`. `language` is the transcription, speech, or source
language; `auto` is available except for `translate`. `system-prompt` replaces the prompt a
mode would otherwise use. Speech goes to `output-path`, or `data/lfm3` in Neu's application data
when that is empty. `video-audio` on `LFM3OmniNode` also feeds the video's soundtrack to the model.

Text and vision default to the model cards' `temperature` 0.1, `top-k` 50, and
`repetition-penalty` 1.1. Long reasoning can fill `max-tokens`; raise it if a run says reasoning
did not finish. Video needs FFmpeg libraries that `torchcodec` can load.

The d1 nodes accept every d1 question type, adding `text`, `number`, `date`, `box`, and `boxes`
to `noul`, `choice`, and `score`, plus `"multiple": true` on `choice`. `LFM3D1OmniNode` reads
`audio` as a 16-bit PCM WAV, which is what `MicrophoneRecordNode` writes.

Model repositories run their own code, so `MODELS` in `lfm3.py` and `D1_MODELS` in `worker.py` pin
revisions, and `bootstrap.py` pins the Transformers version for LFM3. Streaming and LiveASR are
not exposed. Tool calling is used only by Neu's AI agent (`local:LFM3-1.7B`), which sends jobs
with a whole `messages` conversation and the `tools` schemas in place of `content`.

### Apple Silicon: MLX

On Apple Silicon Macs, `LFM3TextNode` and Neu's local agent run LFM3-1.7B in MLX (`lfm3_mlx.py`, a port of
`modeling_lfm3.py`; mlx-lm has LFM2 but not LFM3) with 8-bit weights. `mlx` and `mlx-lm` install into
`lfm3-venv` on those Macs. Choosing `device` `cpu` keeps PyTorch, as do the other LFM3 models. The worker keeps
the model state after the shared system prompt and tools, and after each prompt, so each agent step only reads
new tokens. The cached state is only reused when the new prompt starts with exactly the same tokens. Measured on an M3 Pro (18 GB):

| | PyTorch MPS | MLX 8-bit |
| --- | --- | --- |
| Weights in memory | 3.5 GB | 1.7 GB |
| Peak, 28k-token agent prompt | 12-20 GB, often out of memory | 3.1 GB |
| Decode | not measured | 57 tokens/s |
| Agent step after the first | re-reads the whole prompt | reads only new tokens (0.3-10 s) |

The port matches PyTorch to 4e-4 in logits in float32. 8-bit picks the same next token as bfloat16 98.9% of the
time, at equal loss; 4-bit drops to 91%, so 8-bit is the default (job field `bits`: 0, 4 or 8). For long
prompts on CPU, the PyTorch path also uses chunked attention and 2048-token chunked prefill.

## Fine-tuning LFM3-1.7B

`LFM3FineTuneNode` trains a LoRA adapter (default) or all weights with TRL's `SFTTrainer`, following
Liquid AI's [SFT notebook](https://github.com/Liquid4All/cookbook/blob/main/finetuning/notebooks/lfm3_sft_with_trl.ipynb).
It runs `lfm3_finetune.py` in `lfm3-venv`, which also holds `peft`, `trl`, and `datasets`, and
outputs the result directory as `adapter`. Connect that to `LFM3TextNode`'s `adapter` input.
Results go to `output-directory`, which must be empty, or by default to a new
`lfm3/fine-tunes/<method>-<time>` folder in model storage. `dataset` and `eval-dataset` take a JSONL
or JSON array file, that text, or a list of rows. The status shows each step's loss; `result` holds
the step count, losses, and directories. `learning-rate` 0 picks the method's default. The script
also runs on its own, in any environment with `transformers==5.22.1`, `torch`, `accelerate`,
`peft==0.21.2`, `trl==1.16.0`, and `datasets`:

```sh
python lfm3_finetune.py --data train.jsonl --output my-lora                 # LoRA adapter
python lfm3_finetune.py --data train.jsonl --output my-lora --merge         # and my-lora/merged
python lfm3_finetune.py --data train.jsonl --output my-model --method full  # all weights
```

JSONL rows hold `messages` (optionally with `tools`), `prompt`/`completion`, or `text`. Chat rows
train only assistant turns, using the template's generation markers; prompt/completion rows train
only the completion. Assistant turns without `reasoning` train thinking-off answers, so run the
text node with `thinking` unchecked. LoRA targets every attention, short-conv, and MLP projection
(the script's `--targets` changes this) at rank 16, alpha 32, learning rate 2e-4. Full training defaults to
learning rate 1e-5 and Adafactor, because AdamW's optimizer state alone needs about 14 GB for 1.7B
parameters. Both default to gradient checkpointing, a batch of 1, and 8 accumulation steps.

An 18 GB Apple Silicon Mac trained a small LoRA in under a minute; full training peaked near 16.9 GB,
so larger runs need LoRA or a bigger GPU. `LFM3TextNode`'s `adapter` merges a LoRA adapter into the
pinned base model at load, and a full or merged model replaces it. `keep-loaded` keeps one model per
adapter.

## Reverb-TTS node

`ReverbTTSNode` speaks text with Software Mansion's [Reverb-TTS](https://huggingface.co/software-mansion/Reverb-TTS)
(a 297M-parameter masked-diffusion model pruned from OmniVoice) in English, German, French, Spanish, Italian,
Polish and Portuguese, at 24 kHz, and clones voices zero-shot. `reverb.py` runs the `reverb-tts==1.0.0` package
in its own `models/system-one/reverb-venv` (about 1 GB), with the same `keep-loaded` worker as above. The first
run downloads the `v1.0.0` weights (about 0.6 GB for `int8`) and the Higgs Audio v2 codec (about 1.5 GB) into
`<location>/system-one/huggingface`. The weights are licensed CC BY-NC 4.0, for non-commercial use only.

| Port | Meaning |
| --- | --- |
| `text`, `language` | What to say, and its language (`en`, `de`, `fr`, `es`, `it`, `pl`, `pt`). Any voice speaks any of them |
| `voice` | One of the 16 preset voices, or a voice to clone: an `Audio` value or a path to 3-10 s of one speaker (longer clips make worse takes), or a `.npz` written by `save-voice-path` |
| `voice-text`, `voice-language` | The clip's exact transcript, which cloning needs, and its language |
| `save-voice-path` | Writes the cloned voice as `.npz`, so later runs need neither the clip nor its transcript |
| `seed` | −1 draws one; `seed-used` reports it |
| `speed`, `duration`, `pace` | Length: a factor on the estimate (above 1 is faster), or seconds in place of it. `pace` `speech` estimates from the voice's speaking time, `recording` from the whole clip |
| `steps` | Main sampler passes; 8 is the tuned default |
| `normalize-text` | Reads numbers, dates, money and symbols out as words (Verbalis) |
| `trim-silence`, `play` | Cut silent edges; play the result |
| `output-path` | The extension picks the format (`.wav`, `.mp3`, `.ogg`); empty writes a WAV to `data/reverb` |
| `variant` | `int8` (default), `int4`, `fp16` or `fp32` weights. Only the download differs: every variant runs at the device's precision (bfloat16 on CUDA, float16 on MPS, float32 on CPU) |

Texts estimated over 30 s are spoken in pieces of about 15 s. On an M3 Pro, a kept-loaded model spoke 5.5 s
of speech in under 3 s.

## Model storage

Settings > Artificial Intelligence > Model Storage (`models_directory` in settings.json, managed
by `com.loom.ModelStorage`) chooses where weights go. Selecting a whole drive creates a
`Neu Models` folder on it. Moving copies weights first, switches the setting, and only then
deletes the originals, so a failed or interrupted move changes nothing. If the location goes
missing, nodes report it instead of recreating it on the system disk.

The backends here use `<location>/system-one/huggingface` and `marigold/huggingface`. Python
environments stay in application data. Other Python processes (the Python and Conda nodes,
JoyCaption, SeedVR, SAM 3) get `HF_HOME` and `TORCH_HOME` under the location when one is chosen,
while the Hugging Face login stays where it was, and new
JoyCaption and SeedVR nodes default their `install_dir` to it. OpenPose uses `<location>/openpose/coco`, and
moves weights from the `models/openpose/coco` folder older versions made in the working directory.
Ollama, LM Studio, and ComfyUI manage their own models.

## Verification

Run the Java and Python checks from the repository root.

```sh
mvn -Pextended-tests -Dtest=SystemOneNodesTest,LFM3NodesTest,LFM3FineTuneNodeTest,MicrophoneRecordNodeTest,ReverbTTSNodeTest test
python3 -B test/system_one_test.py
```

The Python suite skips the MLX prompt cache check when `mlx` and `mlx-lm` are absent.
On Apple Silicon, you can run it in a temporary environment with the versions used by the worker.

```sh
uv run --isolated --no-project --with mlx==0.32.4 --with mlx-lm==0.32.2 python -B test/system_one_test.py
```

The default checks use local fixtures. They exercise discovery, validation, cancellation, backend selection,
result handling and setup retries. Adding `-Dreverb.local=true` to the Maven command enables live Reverb-TTS generation.

Upstream: [Laya](https://github.com/he-jev/laya/tree/main),
[CLM model](https://huggingface.co/Contrastive-LM/CLM-v0.1-8B),
[CLM engine](https://github.com/Contrastive-LM/CLM),
[d1-3B](https://huggingface.co/LiquidAI/d1-3B),
[d1-omni-600M](https://huggingface.co/LiquidAI/d1-omni-600M),
[LFM3 collection](https://huggingface.co/collections/LiquidAI/lfm3).
