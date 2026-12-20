"""Official decision engines with automatic Hugging Face downloads on first use."""
import json
from pathlib import Path
import sys


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


def choose_device(requested):
    import torch
    if requested == "auto":
        return "cuda" if torch.cuda.is_available() else "mps" if torch.backends.mps.is_available() else "cpu"
    if requested == "cuda" and not torch.cuda.is_available():
        raise RuntimeError("CUDA requested but unavailable in this Python environment")
    if requested == "mps" and not torch.backends.mps.is_available():
        raise RuntimeError("Apple MPS requested but unavailable on this host")
    if requested not in ("cpu", "cuda", "mps"):
        raise ValueError("Unsupported device: " + requested)
    return requested


class LocalQwenEmbedder:
    """CLM embedder contract: normalized float32 Qwen3-8B last-token vectors.

    Left truncation matches vLLM's truncate_prompt_tokens. Right padding makes
    each sequence's last unmasked token easy to select, including mixed lengths.
    """
    def __init__(self, device, max_tokens, batch_size):
        import torch
        from transformers import AutoModel, AutoTokenizer
        self.device, self.max_tokens, self.batch_size = device, max_tokens, batch_size
        self.tokenizer = AutoTokenizer.from_pretrained("Qwen/Qwen3-8B", padding_side="right", truncation_side="left")
        if self.tokenizer.pad_token_id is None:
            self.tokenizer.pad_token = self.tokenizer.eos_token
        dtype = torch.float32 if device == "cpu" else torch.float16
        if device == "cuda" and torch.cuda.is_bf16_supported():
            dtype = torch.bfloat16
        self.model = AutoModel.from_pretrained("Qwen/Qwen3-8B", torch_dtype=dtype).to(device).eval()

    def embed(self, texts):
        import numpy as np
        import torch
        vectors, tokens = [], 0
        for start in range(0, len(texts), self.batch_size):
            batch = self.tokenizer(texts[start:start + self.batch_size], padding=True,
                                   truncation=True, max_length=self.max_tokens, return_tensors="pt").to(self.device)
            mask = batch["attention_mask"]
            tokens += int(mask.sum().item())
            with torch.inference_mode():
                hidden = self.model(**batch, use_cache=False).last_hidden_state
                last = hidden[torch.arange(hidden.shape[0], device=self.device), mask.sum(dim=1) - 1].float()
                vectors.append(torch.nn.functional.normalize(last, dim=-1).cpu().numpy())
        return np.concatenate(vectors, axis=0), tokens


def loaded(key, label, cache, load):
    """Return the model for key, reusing or replacing the one a serve-mode cache holds."""
    if cache is not None and key in cache:
        progress("Using loaded " + label)
        return cache[key]
    if cache:
        # Release the previous model before loading a different one.
        cache.clear()
        import gc
        gc.collect()
    progress("Downloading/loading " + label)
    model = load()
    if cache is not None:
        cache[key] = model
    return model


def load_laya(checkpoint, device, cache):
    def load():
        import laya
        options = {"device": device}
        if checkpoint != "english":
            options["subfolder"] = checkpoint
        return laya.load("convaiinnovations/laya", **options)
    return loaded(("laya", checkpoint, device), "Laya " + checkpoint + " on " + device, cache, load)


# Pinned revision (these repos run their own model code) and the model card's
# GPU dtype; d1-omni-600M loses accuracy in bfloat16.
D1_MODELS = {
    "d1-3B": ("051bcc464b01b9f92942b364d9586b0ef5912432", "bfloat16"),
    "d1-omni-600M": ("02b55d7076f15129e59ab3f94783f32c4b088674", "float16"),
    "d1-2B": ("10e7671d44e4b37700020b1eed3f594c5f2af0b4", "bfloat16"),
    "d1-Omni-2B": ("431f1d667de5afcc9b0c58b2d9c170a7b38b358b", "bfloat16"),
}
# The LFM3-based models read images and audio from system_one's media argument.
D1_MEDIA_MODELS = ("d1-2B", "d1-Omni-2B")


def load_d1(name, device, cache):
    def load():
        import torch
        from transformers import AutoModel
        revision, gpu_dtype = D1_MODELS[name]
        dtype = torch.float32 if device == "cpu" else getattr(torch, gpu_dtype)
        return AutoModel.from_pretrained("LiquidAI/" + name, revision=revision, trust_remote_code=True,
                                         dtype=dtype).to(device)
    return loaded(("d1", name, device), name + " on " + device, cache, load)


def d1_media(job):
    media = []
    if job.get("images"):
        from PIL import Image
        media = [Image.open(path).convert("RGB") for path in job["images"]]
    return media + [{"type": "audio", "path": path} for path in job.get("audio", [])]


def predict(job, cache=None):
    """Run one job. A cache dict (serve mode) keeps the loaded Laya or d1 model."""
    device = choose_device(job["device"])
    if job["backend"] == "laya":
        agent = load_laya(job["checkpoint"], device, cache)
        progress("Evaluating Laya questions")
        return agent.predict(job["state"], job["questions"])
    if job["backend"] == "d1":
        model = load_d1(job["model"], device, cache)
        media = d1_media(job) or None
        progress("Evaluating d1 questions")
        if job["model"] in D1_MEDIA_MODELS:
            return model.system_one(job.get("state"), job["questions"], media=media)
        return model.system_one(job.get("state"), job["questions"], images=media)
    if job["backend"] == "lfm3" and job.get("task") == "finetune":
        import lfm3_finetune
        return lfm3_finetune.train(job, device)
    if job["backend"] == "lfm3":
        import lfm3
        return lfm3.generate(job, device, cache, loaded)
    if job["backend"] == "reverb":
        import reverb
        return reverb.generate(job, device, cache, loaded)
    if job["backend"] != "clm":
        raise ValueError("Unknown backend")
    from huggingface_hub import hf_hub_download
    from clm import Engine
    progress("Downloading/loading CLM-v0.1-8B heads and Qwen3-8B encoder on " + device)
    checkpoint = hf_hub_download("Contrastive-LM/CLM-v0.1-8B", "CLM_v0.1-8B.pt")
    embedder = LocalQwenEmbedder(device, job["max_tokens"], job["batch_size"])
    engine = Engine(embedder=embedder, checkpoint=checkpoint, device=device, action_cache=0)
    progress("Evaluating CLM questions")
    return engine.answer(job["state"], job["questions"])


def run(request, output, cache=None):
    response = predict(json.loads(Path(request).read_text(encoding="utf-8")), cache)
    Path(output).write_text(json.dumps(response, ensure_ascii=False, allow_nan=False), encoding="utf-8")


def serve():
    """Keep models loaded between jobs. Each stdin line names a request and
    output file; EOF (Neu closed or unloaded the model) ends the process."""
    import traceback
    cache = {}
    for line in sys.stdin:
        if not line.strip():
            continue
        try:
            job = json.loads(line)
            run(job["request"], job["output"], cache)
            print("NEU_DONE", flush=True)
        except Exception as e:
            traceback.print_exc()
            print("NEU_FAILED " + json.dumps(type(e).__name__ + ": " + str(e)), flush=True)


if __name__ == "__main__":
    if sys.argv[1:] == ["--serve"]:
        serve()
    else:
        run(*sys.argv[1:3])
