"""Software Mansion Reverb-TTS: voice-cloning text-to-speech in seven languages, run by worker.py."""
from pathlib import Path
import random


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


REPOSITORY, REVISION = "software-mansion/Reverb-TTS", "v1.0.0"


def preset(name):
    """A preset voice from the pinned release. hf_hub_download falls back to the cache offline,
    unlike TTS.preset_voice, which lists the repository on every call."""
    from huggingface_hub import hf_hub_download
    from reverb_tts import Voice
    try:
        return Voice.load(hf_hub_download(REPOSITORY, "voices/" + name + ".json", revision=REVISION))
    except Exception as e:
        raise ValueError("Unknown Reverb preset voice " + repr(name) + ": " + str(e)) from e


def voice(tts, job):
    source = job.get("voice_file")
    if not source:
        return preset(job["voice"])
    from reverb_tts import Voice
    if Path(source).suffix.lower() in (".npz", ".json"):
        return Voice.load(source)  # saved by save_voice, or a preset file: already encoded
    progress("Encoding the reference voice")
    return tts.voice(source, job["voice_text"], job["voice_language"], prepare=job["normalize"])


def generate(job, device, cache, loaded):
    import soundfile
    import torch
    from reverb_tts import TTS
    variant = job["variant"]

    def load():
        return TTS.from_pretrained(REPOSITORY, variant=variant, revision=REVISION, device=device)
    tts = loaded(("reverb", variant, device), "Reverb-TTS " + variant + " on " + device, cache, load)
    speaker = voice(tts, job)
    if job.get("save_voice"):
        speaker.save(job["save_voice"])
    seed = job["seed"] if job["seed"] >= 0 else random.randrange(2 ** 31)
    options = {"seed": seed, "speed": job["speed"], "pace": job["pace"], "prepare": job["normalize"],
               "trim": job["trim"], "steps": job["steps"]}
    if job["duration"] > 0:
        options["duration"] = job["duration"]
    progress("Speaking")
    audio = tts.generate(job["text"], speaker, job["language"], **options)
    if device == "mps":
        torch.mps.empty_cache()
    soundfile.write(job["audio_output"], audio, tts.sample_rate, subtype="PCM_16")
    return {"audio_path": job["audio_output"], "seed": seed, "sample_rate": tts.sample_rate,
            "seconds": len(audio) / tts.sample_rate}
