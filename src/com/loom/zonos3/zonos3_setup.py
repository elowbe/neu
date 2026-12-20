"""Install Zyphra's ZONOS3-Mini runtime, download the weights a run needs, then become its HTTP server.

Usage: zonos3_setup.py ROOT BACKEND PORT FEATURES
  ROOT      Neu's models/zonos3 folder in application data (runtime source and Python environment)
  BACKEND   mlx (Apple Silicon) or cuda (Linux with an NVIDIA GPU)
  PORT      the port to serve the ZONOS3 v2 API on, at 127.0.0.1
  FEATURES  comma-separated extras, each a larger download: reference, full-decoder, edit

Weights go to the Hugging Face cache named by NEU_HF_HOME, which is Neu's model storage.
Standard library only: this runs on whatever Python the node was given, before any environment exists.
"""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import urllib.request

# The runtime and the weights are pinned together: the servers refuse GGUF files from other releases.
SOURCE = ("Zyphra/ZONOS3-Mini", "96d9e0ec1e39083ed336ac78f24e3dbc93721c0f")
# The forced aligner is a submodule the lock file installs from this path.
SUBMODULES = {"third_party/fusealign-multilingual": ("Zyphra/fusealign-multilingual",
                                                     "64d311875e55e797dafae2a7c3b0c1e45967459f")}
WEIGHTS = ("Zyphra/ZONOS3-Mini", "d2d142a86b1e6aeb4252679673c86ecd86177bf8")
UV = "uv"

# The forced aligner speech editing places words with. Fetched here, not by the server's worker on its
# first edit, where a slow download fails the edit.
ALIGNER = ("Zyphra/fusealign", "a4d58de4f0c6aff1e00f36e27bc58c901a39c359",
           "fusealign-multilingual-cjkft-step2500.safetensors")

# What each feature adds to the download, with its size for the status line. The backbone is the release
# model with the phoneme, start, pause and edit rows added: on text without them it generates the same
# audio as backbone-ptq.gguf, sample for sample.
GGUF = {
    "core": (["gguf/backbone-ptq-edit.gguf", "gguf/zac-keep2.gguf", "gguf/spk-encoder.gguf", "gguf/steer.gguf",
              "gguf/voices/*"], "1.2 GB"),
    "reference": (["gguf/zac-encoder.gguf", "gguf/ssl-teacher.gguf"], "5.6 GB"),
    "full-decoder": (["gguf/zac.gguf"], "2.2 GB"),
    "edit": (["gguf/edit/accents.gguf", "gguf/zac-encoder.gguf", "gguf/ssl-teacher.gguf"], "7.2 GB"),
}
PACKAGES = {"mlx": "zonos3-mlx", "cuda": "zonos3-sgl"}


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


def run(command, **options):
    subprocess.run([str(part) for part in command], check=True, **options)


def fetch(repo, revision, target):
    """Unpacks a pinned GitHub snapshot into target, dropping the archive's top folder."""
    url = "https://codeload.github.com/" + repo + "/tar.gz/" + revision
    archive = target.parent / (target.name + ".tar.gz")
    target.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "generic-client"})) as response, \
            open(archive, "wb") as out:
        shutil.copyfileobj(response, out)
    staging = target.parent / (target.name + ".partial")
    shutil.rmtree(staging, ignore_errors=True)
    staging.mkdir(parents=True)
    with tarfile.open(archive) as tar:
        for member in tar.getmembers():
            parts = Path(member.name).parts[1:]
            if not parts or ".." in parts or member.issym() or member.islnk() or member.isdev():
                continue
            member.name = str(Path(*parts))
            tar.extract(member, staging)
    archive.unlink()
    shutil.rmtree(target, ignore_errors=True)
    staging.rename(target)


def source(root):
    """The pinned runtime checkout. A marker written last makes an interrupted download start over."""
    checkout = root / ("runtime-" + SOURCE[1][:12])
    marker = checkout / "neu-source.json"
    signature = json.dumps([SOURCE, SUBMODULES])
    if not marker.exists() or marker.read_text() != signature:
        progress("Downloading the ZONOS3 runtime")
        fetch(SOURCE[0], SOURCE[1], checkout)
        for path, (repo, revision) in SUBMODULES.items():
            fetch(repo, revision, checkout / path)
        marker.write_text(signature)
        # Runtimes of earlier pins are dead weight once a new one is in place.
        for old in root.glob("runtime-*"):
            if old != checkout:
                shutil.rmtree(old, ignore_errors=True)
    return checkout


def uv(root):
    """uv installs the runtime from its lock file and brings the Python 3.12 it pins."""
    # Not a uv from PATH: an old one cannot read a newer lock file.
    env = root / "uv-venv"
    binary = env / ("Scripts/uv.exe" if os.name == "nt" else "bin/uv")
    if not binary.exists():
        progress("Installing the uv package manager")
        run([sys.executable, "-m", "venv", env])
        python = env / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
        run([python, "-m", "pip", "install", "--quiet", UV])
    return binary


def environment(root, checkout, backend):
    """The runtime's own Python environment, synced exactly to upstream's lock file."""
    python = checkout / ".venv" / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    marker = checkout / ("neu-ready-" + backend + ".json")
    if not python.exists() or not marker.exists():
        progress("Installing ZONOS3 dependencies; this can take several minutes")
        scope = ["--all-packages"] if backend == "cuda" else ["--package", PACKAGES[backend]]
        run([uv(root), "sync", "--locked", "--no-dev", *scope], cwd=checkout)
        marker.write_text("1")
    return python


def weights(python, features):
    """Downloads what is missing into the Hugging Face cache and returns the snapshot folder."""
    patterns, sizes = [], []
    for feature in ["core", *features]:
        files, size = GGUF[feature]
        patterns += [f for f in files if f not in patterns]
        sizes.append(feature + " " + size)
    progress("Checking ZONOS3-Mini weights (" + ", ".join(sizes) + " when first downloaded)")
    script = ("import json, sys; from huggingface_hub import hf_hub_download, snapshot_download; "
              "aligner = json.loads(sys.argv[4]); "
              "aligner and hf_hub_download(aligner[0], aligner[2], revision=aligner[1]); "
              "print('NEU_SNAPSHOT ' + snapshot_download(sys.argv[1], revision=sys.argv[2], "
              "allow_patterns=json.loads(sys.argv[3])), flush=True)")
    aligner = ALIGNER if "edit" in features else None
    done = subprocess.run([str(python), "-c", script, WEIGHTS[0], WEIGHTS[1], json.dumps(patterns),
                           json.dumps(aligner)], check=True, stdout=subprocess.PIPE, text=True)
    for line in done.stdout.splitlines():
        if line.startswith("NEU_SNAPSHOT "):
            return Path(line[len("NEU_SNAPSHOT "):])
    raise RuntimeError("The weight download did not report where it stored the files")


def voices(root, snapshot):
    """The default voices as plain files. In the Hugging Face cache they are links to blobs, and the
    server names a voice after the file a link points to: a hash instead of "Savannah"."""
    folder = root / ("voices-" + WEIGHTS[1][:12])
    marker = folder / "neu-voices.json"
    if not marker.exists():
        shutil.rmtree(folder, ignore_errors=True)
        shutil.copytree(snapshot / "gguf" / "voices", folder)
        marker.write_text("1")
        for old in root.glob("voices-*"):
            if old != folder:
                shutil.rmtree(old, ignore_errors=True)
    return folder


def laci_heads(python, checkout):
    """LANG=PATH alignment heads of every language, which guarded decoding and one-word texts need."""
    # Asked as JSON: upstream's own listing separates entries with spaces, which paths may contain.
    script = ("import json, sys; from zonos3.tts.laci import discover_laci_heads; "
              "print('NEU_HEADS ' + json.dumps({k: str(v) for k, v in discover_laci_heads(sys.argv[1]).items()}))")
    listed = subprocess.run([str(python), "-c", script, str(checkout / "assets" / "laci_heads")],
                            capture_output=True, text=True, cwd=checkout)
    for line in listed.stdout.splitlines():
        if line.startswith("NEU_HEADS "):
            return [lang + "=" + path for lang, path in json.loads(line[len("NEU_HEADS "):]).items()]
    return []


def serve(root, backend, python, checkout, snapshot, port, features):
    heads = laci_heads(python, checkout)
    laci = ["--laci-heads", *heads] if heads else []
    address = ["--host", "127.0.0.1", "--port", str(port)]
    os.chdir(checkout)
    progress("Loading ZONOS3-Mini")
    if backend == "mlx":
        gguf = snapshot / "gguf"
        edit = "edit" in features
        command = [str(python), "-m", "zonos3_mlx", str(gguf / "backbone-ptq-edit.gguf"),
                   *address, "--tts-default-voices-dir", str(voices(root, snapshot)), *laci]
        # Named one by one: the server looks for companions beside the backbone's real file, and in the
        # Hugging Face cache that is a folder of blobs, not this one.
        companions = [("--zac", "zac-keep2.gguf"), ("--zac", "zac.gguf"), ("--spk-encoder", "spk-encoder.gguf"),
                      ("--zac-encoder", "zac-encoder.gguf"), ("--ssl-teacher", "ssl-teacher.gguf"),
                      ("--steer", "steer.gguf")]
        if edit:
            companions.append(("--accent-adapters", "edit/accents.gguf"))
        for flag, name in companions:
            if (gguf / name).exists():
                command += [flag, str(gguf / name)]
        os.execv(command[0], command)
    # The CUDA server reads the PyTorch release from the Hugging Face cache itself, and its kernels
    # need the toolchain variables of upstream's env.sh.
    arguments = ["python", "-m", "zonos3_sgl", "--attention-backend", "fa", "--cache-type", "naive", *address,
                 "--max-running-requests", "2", "--cuda-graph-max-bs", "2", "--max-prefill-length", "256",
                 "--memory-ratio", "0.5", "--tts-default-voices-dir", str(checkout / "assets" / "default_voices"),
                 "--steer-bundle", str(checkout / "assets" / "steering" / "studio_bundle_mect60k_x10.json"),
                 "--phoneme-rows", "hf://Zyphra/ZONOS3-Mini/lm/zonos3_mini/text_rows/pause_tokens_s5000.pt", *laci]
    os.environ["PATH"] = str(python.parent) + os.pathsep + os.environ.get("PATH", "")
    os.environ["ZONOS3_SPEAKER_EMBEDDER_DEVICE"] = "cuda"
    os.execv("/bin/bash", ["/bin/bash", "-c", 'source servers/sgl/scripts/env.sh && exec "$@"', "zonos3", *arguments])


def main():
    root, backend, port = Path(sys.argv[1]), sys.argv[2], int(sys.argv[3])
    features = [f for f in sys.argv[4].split(",") if f] if len(sys.argv) > 4 else []
    if backend not in PACKAGES:
        raise ValueError("Unknown backend: " + backend)
    unknown = [f for f in features if f not in GGUF]
    if unknown:
        raise ValueError("Unknown feature: " + ", ".join(unknown))
    if os.environ.get("NEU_HF_HOME"):
        os.environ["HF_HOME"] = os.environ["NEU_HF_HOME"]
    root.mkdir(parents=True, exist_ok=True)
    checkout = source(root)
    python = environment(root, checkout, backend)
    # The CUDA server downloads its own PyTorch weights on first start.
    snapshot = weights(python, features) if backend == "mlx" else None
    serve(root, backend, python, checkout, snapshot, port, features)


if __name__ == "__main__":
    main()
