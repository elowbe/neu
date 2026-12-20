"""LFM3 text models (LFM3-1.7B) in MLX, for fast, low-memory inference on Apple Silicon.

mlx-lm supports LFM2 but not LFM3, so this ports Liquid AI's modeling_lfm3.py: gated short convolutions
(width 7), full and sliding-window (256) attention with QK norms, a sigmoid per-head output gate and
per-layer-type RoPE (zero-tail partial rotation on full layers), and sandwich norms. register() installs it
as mlx_lm.models.lfm3 so mlx_lm.load, generation, quantization and prompt caches work unchanged.
"""
import sys
from dataclasses import dataclass, field
from typing import Any, List, Optional

import mlx.core as mx
import mlx.nn as nn
from mlx_lm.models.base import BaseModelArgs, create_attention_mask, create_ssm_mask, scaled_dot_product_attention
from mlx_lm.models.cache import ArraysCache, KVCache, RotatingKVCache


@dataclass
class ModelArgs(BaseModelArgs):
    model_type: str
    vocab_size: int
    hidden_size: int
    intermediate_size: int
    num_hidden_layers: int
    num_attention_heads: int
    num_key_value_heads: int
    norm_eps: float
    conv_L_cache: int
    layer_types: List[str]
    rope_parameters: dict
    head_dim: int = 128
    sliding_window: int = 256
    conv_bias: bool = False
    use_sandwich_norm: bool = True
    tie_word_embeddings: bool = True


class ZeroTailRoPE(nn.Module):
    """RoPE over the whole head (rotate-half layout) where only the first `factor * dim / 2` frequency pairs turn;
    the others have zero frequency (an infinite period), matching LFM3's partial rotation."""

    def __init__(self, dim, base, factor=1.0):
        super().__init__()
        self.dim = dim
        angles = int(factor * dim) // 2
        periods = base ** (mx.arange(0, 2 * angles, 2, dtype=mx.float32) / dim)
        self._freqs = mx.concatenate([periods, mx.full((dim // 2 - angles,), mx.inf, dtype=mx.float32)])

    def __call__(self, x, offset=0):
        return mx.fast.rope(x, self.dim, traditional=False, base=None, scale=1.0, offset=offset, freqs=self._freqs)


class Attention(nn.Module):
    def __init__(self, args: ModelArgs, layer_type: str):
        super().__init__()
        self.n_heads, self.n_kv_heads, self.head_dim = args.num_attention_heads, args.num_key_value_heads, args.head_dim
        self.scale = self.head_dim ** -0.5
        dim = args.hidden_size
        self.q_proj = nn.Linear(dim, self.n_heads * self.head_dim, bias=False)
        self.k_proj = nn.Linear(dim, self.n_kv_heads * self.head_dim, bias=False)
        self.v_proj = nn.Linear(dim, self.n_kv_heads * self.head_dim, bias=False)
        self.o_proj = nn.Linear(self.n_heads * self.head_dim, dim, bias=False)
        self.gate_proj = nn.Linear(dim, self.n_heads, bias=False)
        self.q_norm = nn.RMSNorm(self.head_dim, eps=args.norm_eps)
        self.k_norm = nn.RMSNorm(self.head_dim, eps=args.norm_eps)
        rope = args.rope_parameters[layer_type]
        self.rope = ZeroTailRoPE(self.head_dim, rope["rope_theta"], rope.get("partial_rotary_factor", 1.0))

    def __call__(self, x, mask=None, cache=None):
        B, L, _ = x.shape
        q = self.q_norm(self.q_proj(x).reshape(B, L, self.n_heads, -1)).transpose(0, 2, 1, 3)
        k = self.k_norm(self.k_proj(x).reshape(B, L, self.n_kv_heads, -1)).transpose(0, 2, 1, 3)
        v = self.v_proj(x).reshape(B, L, self.n_kv_heads, -1).transpose(0, 2, 1, 3)
        offset = cache.offset if cache is not None else 0
        q, k = self.rope(q, offset), self.rope(k, offset)
        if cache is not None:
            k, v = cache.update_and_fetch(k, v)
        out = scaled_dot_product_attention(q, k, v, cache=cache, scale=self.scale, mask=mask)
        out = out.transpose(0, 2, 1, 3)  # B, L, heads, head_dim
        out = out * mx.sigmoid(self.gate_proj(x))[..., None]
        return self.o_proj(out.reshape(B, L, -1))


class ShortConv(nn.Module):
    def __init__(self, args: ModelArgs):
        super().__init__()
        self.L_cache, self.hidden = args.conv_L_cache, args.hidden_size
        self.conv = nn.Conv1d(args.hidden_size, args.hidden_size, kernel_size=args.conv_L_cache,
                              groups=args.hidden_size, bias=args.conv_bias)
        self.in_proj = nn.Linear(args.hidden_size, 3 * args.hidden_size, bias=args.conv_bias)
        self.out_proj = nn.Linear(args.hidden_size, args.hidden_size, bias=args.conv_bias)

    def __call__(self, x, mask=None, cache=None):
        B, C, xx = mx.split(self.in_proj(x), 3, axis=-1)
        bx = B * xx
        if mask is not None:
            bx = mx.where(mask[..., None], bx, 0)
        keep = self.L_cache - 1
        if cache is not None:
            state = cache[0] if cache[0] is not None else mx.zeros((bx.shape[0], keep, self.hidden), dtype=bx.dtype)
            bx = mx.concatenate([state, bx], axis=1)
            cache[0] = bx[:, -keep:, :]
            cache.advance(x.shape[1])
        else:
            bx = mx.pad(bx, [(0, 0), (keep, 0), (0, 0)])
        return self.out_proj(C * self.conv(bx))


class MLP(nn.Module):
    def __init__(self, args: ModelArgs):
        super().__init__()
        self.w1 = nn.Linear(args.hidden_size, args.intermediate_size, bias=False)
        self.w3 = nn.Linear(args.hidden_size, args.intermediate_size, bias=False)
        self.w2 = nn.Linear(args.intermediate_size, args.hidden_size, bias=False)

    def __call__(self, x):
        return self.w2(nn.silu(self.w1(x)) * self.w3(x))


class DecoderLayer(nn.Module):
    def __init__(self, args: ModelArgs, layer_type: str):
        super().__init__()
        self.layer_type = layer_type
        self.is_attention_layer = layer_type != "conv"
        if self.is_attention_layer:
            self.self_attn = Attention(args, layer_type)
        else:
            self.conv = ShortConv(args)
        self.feed_forward = MLP(args)
        self.operator_norm = nn.RMSNorm(args.hidden_size, eps=args.norm_eps)
        self.ffn_norm = nn.RMSNorm(args.hidden_size, eps=args.norm_eps)
        self.sandwich = args.use_sandwich_norm
        if self.sandwich:
            self.post_operator_norm = nn.RMSNorm(args.hidden_size, eps=args.norm_eps)
            self.post_ffn_norm = nn.RMSNorm(args.hidden_size, eps=args.norm_eps)

    def __call__(self, x, mask=None, cache=None):
        op = self.self_attn if self.is_attention_layer else self.conv
        r = op(self.operator_norm(x), mask=mask, cache=cache)
        if self.sandwich:
            r = self.post_operator_norm(r)
        h = x + r
        f = self.feed_forward(self.ffn_norm(h))
        if self.sandwich:
            f = self.post_ffn_norm(f)
        return h + f


class Lfm3Model(nn.Module):
    def __init__(self, args: ModelArgs):
        super().__init__()
        self.args = args
        self.embed_tokens = nn.Embedding(args.vocab_size, args.hidden_size)
        self.layers = [DecoderLayer(args, t) for t in args.layer_types]
        self.embedding_norm = nn.RMSNorm(args.hidden_size, eps=args.norm_eps)
        types = args.layer_types
        self.first = {t: types.index(t) for t in set(types)}

    def __call__(self, inputs, cache=None, input_embeddings=None):
        h = input_embeddings if input_embeddings is not None else self.embed_tokens(inputs)
        if cache is None:
            cache = [None] * len(self.layers)
        masks = {}
        if "full_attention" in self.first:
            masks["full_attention"] = create_attention_mask(h, cache[self.first["full_attention"]])
        if "sliding_attention" in self.first:
            masks["sliding_attention"] = create_attention_mask(h, cache[self.first["sliding_attention"]],
                                                               window_size=self.args.sliding_window)
        if "conv" in self.first:
            masks["conv"] = create_ssm_mask(h, cache[self.first["conv"]])
        for layer, c in zip(self.layers, cache):
            h = layer(h, masks[layer.layer_type], cache=c)
        return self.embedding_norm(h)


class Model(nn.Module):
    def __init__(self, args: ModelArgs):
        super().__init__()
        self.args = args
        self.model_type = args.model_type
        self.model = Lfm3Model(args)
        if not args.tie_word_embeddings:
            self.lm_head = nn.Linear(args.hidden_size, args.vocab_size, bias=False)

    def __call__(self, inputs, cache=None, input_embeddings=None):
        out = self.model(inputs, cache, input_embeddings)
        if self.args.tie_word_embeddings:
            return self.model.embed_tokens.as_linear(out)
        return self.lm_head(out)

    def sanitize(self, weights):
        clean = {}
        for name, value in weights.items():
            if "rotary_emb" in name:
                continue
            if name.endswith("conv.conv.weight") and value.shape[-1] > value.shape[1]:
                value = value.transpose(0, 2, 1)  # torch (out, 1, k) -> MLX (out, k, 1)
            if self.args.tie_word_embeddings and name == "lm_head.weight":
                continue
            clean[name] = value
        return clean

    @property
    def layers(self):
        return self.model.layers

    def make_cache(self):
        return [KVCache() if l.layer_type == "full_attention"
                else RotatingKVCache(max_size=self.args.sliding_window) if l.layer_type == "sliding_attention"
                else ArraysCache(size=1) for l in self.layers]


def register():
    """Makes mlx_lm.load resolve model_type "lfm3" to this module."""
    sys.modules["mlx_lm.models.lfm3"] = sys.modules[__name__]


# ---------------------------------------------------------------- loading and generation
PREFILL_STEP = 2048


def available():
    """MLX runs on Apple Silicon Macs only."""
    import platform
    if sys.platform != "darwin" or platform.machine() != "arm64":
        return False
    try:
        import mlx.core  # noqa: F401
        import mlx_lm  # noqa: F401
        return True
    except ImportError:
        return False


def merge_lora(model, adapter):
    """Adds a PEFT LoRA adapter's B @ A * (alpha / r) into the matching weights before quantization."""
    import json
    from pathlib import Path
    config = json.loads((Path(adapter) / "adapter_config.json").read_text())
    scale = config["lora_alpha"] / config["r"]
    weights = mx.load(str(Path(adapter) / "adapter_model.safetensors"))
    modules = dict(model.named_modules())
    merged = 0
    for name, a in weights.items():
        if ".lora_A." not in name:
            continue
        b = weights[name.replace(".lora_A.", ".lora_B.")]
        # base_model.model.model.layers.3.self_attn.q_proj.lora_A.weight -> model.layers.3.self_attn.q_proj
        path = name.split("base_model.model.", 1)[-1].split(".lora_A.")[0]
        layer = modules[path]
        delta = (b.astype(mx.float32) @ a.astype(mx.float32)) * scale
        layer.weight = (layer.weight.astype(mx.float32) + delta).astype(layer.weight.dtype)
        merged += 1
    if not merged:
        raise ValueError("No LoRA weights found in " + adapter)


def load(repo, revision, adapter=None, kind=None, bits=8):
    """Loads LFM3 for MLX from the Hugging Face cache (or a fine-tuned model directory), merging a LoRA adapter
    and quantizing to `bits` (0 keeps bfloat16)."""
    register()
    from mlx_lm import load as mlx_load
    if kind == "full":
        path = adapter
    else:
        from huggingface_hub import snapshot_download
        path = snapshot_download(repo, revision=revision)
    model, tokenizer = mlx_load(path, model_config={"model_type": "lfm3"}, tokenizer_config={"trust_remote_code": True})
    if kind == "lora":
        merge_lora(model, adapter)
    if bits:
        nn.quantize(model, group_size=64, bits=bits)
    mx.eval(model.parameters())
    return Runtime(model, tokenizer)


class PromptStore:
    """Cache states saved at exact token prefixes. LFM3's conv state cannot be rolled back, so a state is only
    reusable by a prompt that starts with all of its tokens. Keeps the system-prompt states (shared by every
    conversation) and the most recent conversation states (extended by the next agent step)."""

    def __init__(self, systems=2, recent=2):
        self.limits = {"system": systems, "recent": recent}
        self.entries = {"system": [], "recent": []}

    def nearest(self, tokens):
        """(copy of the longest saved state whose tokens prefix `tokens`, its length), or (None, 0)."""
        import copy
        best = None
        for kind in self.entries:
            for saved, state in self.entries[kind]:
                if len(saved) <= len(tokens) and (best is None or len(saved) > len(best[0])) and tokens[:len(saved)] == saved:
                    best = (saved, state)
        return (copy.deepcopy(best[1]), len(best[0])) if best else (None, 0)

    def save(self, kind, tokens, state):
        import copy
        entries = [e for e in self.entries[kind] if e[0] != tokens]
        entries.append((list(tokens), copy.deepcopy(state)))
        self.entries[kind] = entries[-self.limits[kind]:]


class Runtime:
    """A loaded model plus saved prompt states: the next agent step (the same conversation plus the new reply and
    tool results), and every conversation that shares the system prompt and tools, only prefill what is new."""

    def __init__(self, model, tokenizer):
        self.model, self.tokenizer = model, tokenizer
        self.prompts = PromptStore()

    def _prefill(self, cache, tokens, saves, start):
        """Runs tokens through the model from absolute position start, saving the state at each position in saves."""
        pos = start
        while tokens:
            stop = min([s for s in saves if s > pos] + [pos + PREFILL_STEP, pos + len(tokens)])
            step, tokens = tokens[:stop - pos], tokens[stop - pos:]
            self.model(mx.array([step]), cache=cache)
            mx.eval([c.state for c in cache])
            pos = stop
            if pos in saves:
                self.prompts.save(saves[pos], self.all_tokens[:pos], cache)
            mx.clear_cache()

    def generate(self, tokens, prefix_length, max_tokens, temperature, top_k, repetition_penalty, progress=None):
        """Generates after `tokens`; prefix_length marks the shared system-prompt boundary. Returns (ids, reused)."""
        from mlx_lm.generate import generate_step
        from mlx_lm.sample_utils import make_logits_processors, make_sampler
        self.all_tokens = list(tokens)
        prompt = self.all_tokens[:-1]
        cache, reused = self.prompts.nearest(prompt)
        if cache is None:
            cache = self.model.make_cache()
        saves = {}
        if reused < prefix_length <= len(prompt):
            saves[prefix_length] = "system"
        if reused < len(prompt):
            saves[len(prompt)] = "recent"
        if progress and len(prompt) > reused:
            progress(f"Reading {len(prompt) - reused} new prompt tokens ({reused} cached)")
        self._prefill(cache, prompt[reused:], saves, reused)
        sampler = make_sampler(temp=temperature or 0.0, top_k=top_k if temperature else 0)
        processors = make_logits_processors(repetition_penalty=repetition_penalty, repetition_context_size=64) \
            if repetition_penalty and repetition_penalty != 1 else None
        eos = set(self.tokenizer.eos_token_ids)
        out = []
        for token, _ in generate_step(mx.array(self.all_tokens[-1:]), self.model, max_tokens=max_tokens, sampler=sampler,
                                      logits_processors=processors, prompt_cache=cache):
            token = int(token)
            if token in eos:
                break
            out.append(token)
        mx.clear_cache()
        return out, reused
