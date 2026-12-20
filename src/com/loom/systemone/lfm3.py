"""Transformers inference for Liquid AI's LFM3 text, vision, audio, and omni models."""
# Pinned revisions (these repos run their own model code) and model family.
MODELS = {
    "LFM3-1.7B": ("ac2586a34f1a1c03329dbdcdefabd8b6478ddaa7", "text"),
    "LFM3-VL-2B": ("ba44bd51db20a2753f28c273a1571ccaa210d954", "vision"),
    "LFM3-Audio-2B": ("0295e4130594c06800fd25451d97139ac2da1aff", "speech"),
    "LFM3-Omni-2B": ("5797d07c125503bd4f4c0e7f915ae2d3d703e8de", "speech"),
}
SPEECH_RATE = 24000
# The model cards' sampling parameters for generated speech.
SPEECH_SAMPLING = {
    "LFM3-Audio-2B": dict(audio_temperature=1.0, audio_top_k=128, audio_repetition_penalty=1.1,
                          audio_repetition_window=4096),
    "LFM3-Omni-2B": dict(audio_temperature=0.4, audio_repetition_penalty=1.2),
}
AUDIO_OPENINGS = {"speech": "<|audio_start|>", "interleaved": "<|mixed_start|>"}
OMNI_MODES = {"text": "text", "speech": "audio", "interleaved": "interleaved"}


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


CHUNK = 512


def chunked_attention(module, query, key, value, attention_mask, scaling=None, dropout=0.0, sliding_window=None, **kwargs):
    """Causal attention in query chunks for one unpadded sequence. Apple GPUs and CPUs have no memory-efficient
    kernel, so a 20k-token agent prompt would otherwise build ~13 GB of scores at once. The queries are the last
    query-length positions of the keys (prefill, or decoding against the cache)."""
    import torch
    groups = module.num_key_value_groups
    key = key.repeat_interleave(groups, dim=1)
    value = value.repeat_interleave(groups, dim=1)
    q_len, k_len = query.shape[2], key.shape[2]
    offset = k_len - q_len
    outputs = []
    for start in range(0, q_len, CHUNK):
        end = min(q_len, start + CHUNK)
        lo = 0 if sliding_window is None else max(0, offset + start - sliding_window + 1)
        q, k, v = query[:, :, start:end], key[:, :, lo:offset + end], value[:, :, lo:offset + end]
        qpos = torch.arange(offset + start, offset + end, device=q.device)[:, None]
        kpos = torch.arange(lo, offset + end, device=q.device)[None, :]
        allowed = kpos <= qpos
        if sliding_window is not None:
            allowed &= qpos - kpos < sliding_window
        scores = torch.matmul(q, k.transpose(-1, -2)) * scaling
        scores = scores.masked_fill(~allowed, float("-inf"))
        outputs.append(torch.matmul(torch.softmax(scores.float(), dim=-1).to(v.dtype), v))
    return torch.cat(outputs, dim=2).transpose(1, 2).contiguous(), None


def register_chunked_attention():
    from transformers import AttentionInterface, AttentionMaskInterface
    AttentionInterface.register("lfm3_chunked", chunked_attention)
    AttentionMaskInterface.register("lfm3_chunked", lambda *args, **kwargs: None)


def adapter_kind(path):
    """A fine-tuning result from lfm3_finetune.py: a PEFT "lora" adapter or a "full" model directory."""
    if not path:
        return None
    from pathlib import Path
    if (Path(path) / "adapter_config.json").is_file():
        return "lora"
    if (Path(path) / "config.json").is_file():
        return "full"
    raise ValueError("adapter must be a LoRA adapter or fine-tuned model directory: " + path)


def load(name, device, cache, loaded, adapter=None):
    def build():
        import torch
        import transformers as t
        revision, family = MODELS[name]
        repo = "LiquidAI/" + name
        kind = adapter_kind(adapter)
        if kind == "full":
            # A fully fine-tuned model is its own checkpoint; the pin only applies to the hub repo.
            repo, revision = adapter, None
        model_class = {"text": t.AutoModelForCausalLM, "vision": t.AutoModelForImageTextToText,
                       "speech": t.AutoModelForMultimodalLM}[family]
        processor_class = t.AutoTokenizer if family == "text" else t.AutoProcessor
        dtype = torch.float32 if device == "cpu" else torch.bfloat16
        options = dict(revision=revision, trust_remote_code=True, dtype=dtype)
        if family == "text" and device != "cuda":
            register_chunked_attention()
            options["attn_implementation"] = "lfm3_chunked"
        model = model_class.from_pretrained(repo, **options).to(device)
        if kind == "lora":
            from peft import PeftModel
            # Merging removes the adapter's per-token overhead during generation.
            model = PeftModel.from_pretrained(model, adapter).merge_and_unload()
        processor = processor_class.from_pretrained(repo, revision=revision, trust_remote_code=True)
        codec = processor.audio_tokenizer.to(device=device).eval() if family == "speech" else None
        return model.eval(), processor, codec
    label = name + (" + " + adapter if adapter else "") + " on " + device
    return loaded(("lfm3", name, adapter, device), label, cache, build)


def conversation(job):
    messages = [{"role": "system", "content": job["system"]}] if job.get("system") else []
    if "messages" in job:
        # A whole conversation (Neu's local agent): user, assistant with tool_calls, and tool turns.
        return messages + job["messages"]
    content = job["content"]
    # A lone text part stays a plain string, as in the model cards' examples.
    only_text = len(content) == 1 and content[0]["type"] == "text"
    messages.append({"role": "user", "content": content[0]["text"] if only_text else content})
    opening = assistant_opening(job)
    if opening is not None:
        messages.append({"role": "assistant", "content": opening})
    return messages


def assistant_opening(job):
    """LFM3-Audio selects its output by prefilling the assistant turn; Omni uses generation_mode."""
    if job["model"] != "LFM3-Audio-2B":
        return None
    if job["output"] != "text":
        return AUDIO_OPENINGS[job["output"]]
    if job.get("thinking") is None:
        return None
    return "<think>" if job["thinking"] else "<think></think>"


def template_options(job):
    options = dict(tokenize=True, return_dict=True, return_tensors="pt")
    if assistant_opening(job) is None:
        options["add_generation_prompt"] = True
    else:
        options["continue_final_message"] = True
    if MODELS[job["model"]][1] != "speech":
        options["enable_thinking"] = job["thinking"]
    if job.get("tools"):
        options["tools"] = job["tools"]
    if job.get("video_audio"):
        options.update(load_audio_from_video=True, processor_kwargs={"use_audio_in_video": True})
    return options


def generation_options(job):
    options = dict(max_new_tokens=job["max_tokens"])
    temperature = job.get("temperature")
    if temperature:
        options.update(do_sample=True, temperature=temperature, top_k=job["top_k"],
                       repetition_penalty=job["repetition_penalty"])
    elif temperature == 0:
        options.update(do_sample=False, repetition_penalty=job["repetition_penalty"])
    name, output = job["model"], job["output"]
    if MODELS[name][1] == "text" and job.get("device_resolved") != "cuda":
        # Prefill long agent prompts 2048 tokens at a time: same tokens, a fraction of the memory, ~8x faster on MPS.
        options["prefill_chunk_size"] = 2048
    if name == "LFM3-Omni-2B":
        options["generation_mode"] = OMNI_MODES[output]
    if name == "LFM3-Audio-2B":
        options["return_dict_in_generate"] = True
        if output == "text":
            options.update(suppress_mixed=True, suppress_audio_out=True)
    if output != "text":
        options.update(SPEECH_SAMPLING[name])
    return options


def split_reasoning(text):
    """Separate an answer from reasoning, which Omni and non-reasoning turns leave empty."""
    reasoning, separator, answer = text.rpartition("</think>")
    if not separator:
        return text.strip(), ""
    return answer.strip(), reasoning.replace("<think>", "").strip()


def write_speech(outputs, codec, path):
    import soundfile
    length = int(outputs.audio_lengths[0])
    if length < 1:
        raise RuntimeError("The model produced no speech; increase max-tokens or reword the prompt")
    waveform = codec.decode(outputs.audio_codes[:1, :, :length]).audio_values[0]
    soundfile.write(path, waveform.squeeze().float().cpu().numpy(), SPEECH_RATE)


def use_mlx(job, device):
    """Text models on Apple Silicon run in MLX: about a quarter of PyTorch-MPS's memory, faster decoding, and prompt
    caching across agent steps. device "cpu" (or "cuda" elsewhere) keeps PyTorch."""
    if MODELS[job["model"]][1] != "text" or device != "mps":
        return False
    import lfm3_mlx
    return lfm3_mlx.available()


def generate_mlx(job, cache, loaded):
    import lfm3_mlx
    name, adapter = job["model"], job.get("adapter")
    bits = int(job.get("bits", 8))
    repo, revision = "LiquidAI/" + name, MODELS[name][0]
    kind = adapter_kind(adapter)
    label = name + (" + " + adapter if adapter else "") + f" (MLX, {bits or 16}-bit)"
    runtime = loaded(("lfm3-mlx", name, adapter, bits), label, cache,
                     lambda: lfm3_mlx.load(repo, revision, adapter, kind, bits))
    tokenizer = runtime.tokenizer._tokenizer
    messages = conversation(job)
    options = dict(tokenize=True, return_dict=True, add_generation_prompt=True, enable_thinking=job["thinking"])
    if job.get("tools"):
        options["tools"] = job["tools"]
    ids = list(tokenizer.apply_chat_template(messages, **options)["input_ids"])
    # The system prompt and tools are the same in every conversation: cache the state right after them.
    prefix = 0
    if messages and messages[0]["role"] == "system":
        head = dict(options, add_generation_prompt=False)
        head_ids = list(tokenizer.apply_chat_template(messages[:1], **head)["input_ids"])
        prefix = len(head_ids) if ids[:len(head_ids)] == head_ids else 0
    progress("Generating with " + name)
    out, reused = runtime.generate(ids, prefix, job["max_tokens"], job.get("temperature"), job.get("top_k", 0),
                                   job.get("repetition_penalty"), progress)
    text = tokenizer.decode(out, skip_special_tokens=True)
    if job.get("thinking") and "</think>" not in text and len(out) >= job["max_tokens"]:
        raise RuntimeError("Reasoning did not finish; increase max-tokens")
    answer, reasoning = split_reasoning(text)
    return dict(text=answer, reasoning=reasoning,
                usage=dict(input_tokens=len(ids), cached_tokens=reused, output_tokens=len(out)))


def generate(job, device, cache, loaded):
    if use_mlx(job, device):
        return generate_mlx(job, cache, loaded)
    import torch
    model, processor, codec = load(job["model"], device, cache, loaded, job.get("adapter"))
    job = dict(job, device_resolved=device)
    inputs = processor.apply_chat_template(conversation(job), **template_options(job)).to(device)
    progress("Generating with " + job["model"])
    with torch.inference_mode():
        outputs = model.generate(**inputs, **generation_options(job))
        if job["output"] != "text":
            write_speech(outputs, codec, job["audio_output"])
    if device == "mps":
        # Freed prefill blocks stay reserved otherwise, and a long agent session grows into swap.
        torch.mps.empty_cache()
    sequences = getattr(outputs, "sequences", outputs)
    start = inputs["input_ids"].shape[1]
    lengths = getattr(outputs, "sequence_lengths", None)
    generated = sequences[0, start:] if lengths is None else sequences[0, start:lengths[0]]
    count = int(generated.shape[0])
    text = processor.decode(generated, skip_special_tokens=True)
    if job.get("thinking") and "</think>" not in text and count >= job["max_tokens"]:
        raise RuntimeError("Reasoning did not finish; increase max-tokens")
    answer, reasoning = split_reasoning(text)
    response = dict(text=answer, reasoning=reasoning, usage=dict(input_tokens=start, output_tokens=count))
    if job["output"] != "text":
        response["audio_path"] = job["audio_output"]
    return response
