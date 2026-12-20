"""Fine-tune LFM3-1.7B with a LoRA adapter or full weights (TRL SFT, after Liquid AI's cookbook notebook).

Usage: lfm3_finetune.py --data train.jsonl --output DIR [--method lora|full] [--eval eval.jsonl] ...
Neu's LFM3FineTuneNode runs the same train() through worker.py.

Each JSONL row is one of:
  {"messages": [...], "tools": [...]?}  chat; loss on assistant turns only (tool calls included)
  {"prompt": [...], "completion": [...]}  loss on the completion only
  {"text": "..."}                         raw text; loss on every token (continued pretraining)
Assistant turns without reasoning train the `<think></think>` (thinking off) format; add a
`reasoning` field to an assistant message to train reasoning.

LoRA writes a PEFT adapter to DIR (and, with --merge, a standalone model to DIR/merged).
Full writes a standalone model to DIR. Both load with lfm3.py's `adapter` job field.
"""
import argparse
import json
from pathlib import Path

BASE = "LiquidAI/LFM3-1.7B"
REVISION = "ac2586a34f1a1c03329dbdcdefabd8b6478ddaa7"  # Same pin as MODELS in lfm3.py
# Every linear projection: attention (q/k/v/o), short-conv (in/out), and MLP (w1/w2/w3).
# The per-head attention gate (gate_proj) is optional and left out, as in Liquid's notebook.
LORA_TARGETS = ["q_proj", "k_proj", "v_proj", "o_proj", "in_proj", "out_proj", "w1", "w2", "w3"]
# Job fields a caller may omit. A learning rate or optimizer of None picks the method's default.
DEFAULTS = dict(eval=None, method="lora", base=BASE, revision=REVISION, epochs=1, learning_rate=None,
                batch_size=1, grad_accum=8, max_length=2048, rank=16, alpha=32, dropout=0.05,
                targets=LORA_TARGETS, optim=None, gradient_checkpointing=True, merge=False, max_steps=-1)


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


def read_dataset(path):
    from datasets import Dataset
    rows = [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line.strip()]
    if not rows:
        raise ValueError(path + " has no rows")
    kinds = {("messages" if "messages" in r else "prompt" if "prompt" in r else "text" if "text" in r else None) for r in rows}
    if None in kinds or len(kinds) > 1:
        raise ValueError(path + ": every row needs the same one of messages, prompt/completion, or text")
    for row in rows:
        for message in row.get("messages", []) + row.get("prompt", []) + row.get("completion", []):
            # The template needs tool-call arguments as mappings, not JSON strings.
            for call in message.get("tool_calls") or []:
                function = call.get("function", call)
                if isinstance(function.get("arguments"), str):
                    function["arguments"] = json.loads(function["arguments"] or "{}")
    return Dataset.from_list(rows), kinds.pop()


def train(job, device):
    """Train on job["data"] and save to job["output"]; returns a summary naming the result directory."""
    import torch
    from transformers import AutoModelForCausalLM, AutoTokenizer, TrainerCallback
    from trl import SFTConfig, SFTTrainer

    job = {**DEFAULTS, **{k: v for k, v in job.items() if v is not None}}
    if job["method"] not in ("lora", "full"):
        raise ValueError("method must be lora or full")
    lora = job["method"] == "lora"
    output = Path(job["output"])
    if output.exists() and any(output.iterdir()):
        raise ValueError("Output directory is not empty: " + str(output))
    train_data, kind = read_dataset(job["data"])
    evaluation = read_dataset(job["eval"])[0] if job["eval"] else None

    progress("Loading " + job["base"] + " on " + device)
    revision = None if Path(job["base"]).is_dir() else job["revision"]
    # bf16 halves memory and is the checkpoint's dtype; CPU and pre-Ampere GPUs train in float32.
    bf16 = device == "mps" or (device == "cuda" and torch.cuda.is_bf16_supported(including_emulation=False))
    dtype = torch.bfloat16 if bf16 else torch.float32
    tokenizer = AutoTokenizer.from_pretrained(job["base"], revision=revision, trust_remote_code=True)
    model = AutoModelForCausalLM.from_pretrained(job["base"], revision=revision, trust_remote_code=True, dtype=dtype).to(device)

    peft_config = None
    if lora:
        from peft import LoraConfig
        peft_config = LoraConfig(r=job["rank"], lora_alpha=job["alpha"], lora_dropout=job["dropout"],
                                 task_type="CAUSAL_LM", target_modules=list(job["targets"]))
    config = SFTConfig(
        output_dir=str(output),
        num_train_epochs=job["epochs"],
        max_steps=job["max_steps"],
        per_device_train_batch_size=job["batch_size"],
        gradient_accumulation_steps=job["grad_accum"],
        learning_rate=job["learning_rate"] or (2e-4 if lora else 1e-5),
        lr_scheduler_type="cosine",
        warmup_steps=0.05,
        # AdamW's state alone needs about 14 GB for full training; Adafactor's is a fraction of that.
        optim=job["optim"] or ("adamw_torch" if lora else "adafactor"),
        max_length=job["max_length"],
        gradient_checkpointing=job["gradient_checkpointing"],
        assistant_only_loss=kind == "messages",
        bf16=bf16,
        logging_steps=1,
        disable_tqdm=True,
        save_strategy="no",
        eval_strategy="epoch" if evaluation is not None else "no",
        report_to="none",
        use_cpu=device == "cpu",
    )

    class Progress(TrainerCallback):
        def on_log(self, args, state, control, logs=None, **kwargs):
            if logs and "loss" in logs:
                progress(f"Training step {state.global_step}/{state.max_steps}, loss {float(logs['loss']):.4g}")

    trainer = SFTTrainer(model=model, args=config, train_dataset=train_data, eval_dataset=evaluation,
                         processing_class=tokenizer, peft_config=peft_config, callbacks=[Progress()])
    progress("Training " + job["method"] + " on " + str(len(train_data)) + " " + kind + " rows")
    result = trainer.train()

    progress("Saving to " + str(output))
    trainer.save_model(str(output))
    tokenizer.save_pretrained(str(output))
    summary = dict(adapter=str(output.resolve()), method=job["method"], base=job["base"], revision=revision,
                   data_format=kind, rows=len(train_data), steps=result.global_step, train_loss=result.training_loss)
    if evaluation is not None:
        summary["eval_loss"] = trainer.evaluate()["eval_loss"]
    if lora and job["merge"]:
        progress("Merging adapter into " + str(output / "merged"))
        merged = trainer.model.merge_and_unload()
        merged.save_pretrained(str(output / "merged"))
        tokenizer.save_pretrained(str(output / "merged"))
        summary["merged"] = str((output / "merged").resolve())
    (output / "neu-finetune.json").write_text(json.dumps(summary, indent=2))
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--data", required=True)
    parser.add_argument("--eval")
    parser.add_argument("--output", required=True)
    parser.add_argument("--method", choices=["lora", "full"], default="lora")
    parser.add_argument("--base", default=BASE, help="Hub repo or local model directory")
    parser.add_argument("--revision", default=REVISION)
    parser.add_argument("--epochs", type=float, default=1)
    parser.add_argument("--learning-rate", type=float, help="Default 2e-4 for LoRA, 1e-5 for full")
    parser.add_argument("--batch-size", type=int, default=1)
    parser.add_argument("--grad-accum", type=int, default=8)
    parser.add_argument("--max-length", type=int, default=2048)
    parser.add_argument("--rank", type=int, default=16)
    parser.add_argument("--alpha", type=int, default=32)
    parser.add_argument("--dropout", type=float, default=0.05)
    parser.add_argument("--targets", default=",".join(LORA_TARGETS), help="Comma-separated LoRA modules")
    parser.add_argument("--optim", help="Default adamw_torch; full fine-tuning defaults to adafactor to save memory")
    parser.add_argument("--no-gradient-checkpointing", action="store_true")
    parser.add_argument("--merge", action="store_true", help="LoRA: also save a merged model to OUTPUT/merged")
    parser.add_argument("--max-steps", type=int, default=-1)
    parser.add_argument("--device", default="auto", choices=["auto", "cuda", "mps", "cpu"])
    args = vars(parser.parse_args())
    args["targets"] = [t.strip() for t in args["targets"].split(",") if t.strip()]
    args["gradient_checkpointing"] = not args.pop("no_gradient_checkpointing")
    device = args.pop("device")
    if device == "auto":
        import torch
        device = "cuda" if torch.cuda.is_available() else "mps" if torch.backends.mps.is_available() else "cpu"
    print(json.dumps(train(args, device), indent=2))


if __name__ == "__main__":
    main()
