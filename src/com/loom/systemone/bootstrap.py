"""Install private backend environments, then run inference (stdlib-only entry point)."""
import contextlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


def python_candidates():
    # Finder-launched macOS apps often see /usr/bin/python3 (Apple's 3.9),
    # even when a newer Python is installed outside the app's PATH.
    versions = ("3.11", "3.12", "3.13", "3.10", "3.14")
    for name in ["python" + v for v in versions] + ["python3", "python"]:
        found = shutil.which(name)
        if found:
            yield found
    if sys.platform == "darwin":
        for version in versions:
            yield "/Library/Frameworks/Python.framework/Versions/" + version + "/bin/python" + version
            for prefix in ("/opt/homebrew", "/usr/local"):
                yield prefix + "/bin/python" + version
                yield prefix + "/opt/python@" + version + "/bin/python" + version
        for prefix in ("/opt/homebrew", "/usr/local"):
            yield prefix + "/bin/python3"


def setup_python():
    if sys.version_info >= (3, 10):
        return sys.executable
    seen = {os.path.realpath(sys.executable)}
    probe = "import json,sys,venv; print(json.dumps([sys.executable, list(sys.version_info[:3])]))"
    for candidate in python_candidates():
        resolved = os.path.realpath(candidate)
        if resolved in seen:
            continue
        seen.add(resolved)
        try:
            result = subprocess.run([candidate, "-I", "-c", probe], capture_output=True,
                                    text=True, timeout=10, check=True)
            executable, version = json.loads(result.stdout)
            if tuple(version) >= (3, 10):
                progress("Using Python " + ".".join(map(str, version)) + " at " + executable)
                return executable
        except (OSError, subprocess.SubprocessError, ValueError, TypeError):
            continue
    raise RuntimeError(
        "Neu launched " + sys.executable + " (Python " + ".".join(map(str, sys.version_info[:3]))
        + "). No Python 3.10+ installation was found. Set python-command to the full path "
        + "of your Python 3.11 executable (run: python3.11 -c 'import sys; print(sys.executable)').")


@contextlib.contextmanager
def setup_lock(path):
    # OS locks are released on process death, including graph cancellation.
    with path.open("a+b") as lock:
        if os.name == "nt":
            import msvcrt
            import time
            lock.write(b"0")
            lock.flush()
            while True:
                try:
                    lock.seek(0)
                    msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
                    break
                except OSError:
                    time.sleep(0.2)
        else:
            import fcntl
            fcntl.flock(lock, fcntl.LOCK_EX)
        try:
            yield
        finally:
            if os.name == "nt":
                lock.seek(0)
                msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(lock, fcntl.LOCK_UN)


def prepare(root, backend):
    base_python = setup_python()
    root.mkdir(parents=True, exist_ok=True)
    env = root / (backend + "-venv")
    python = env / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    # CLM's default dependency set pulls vLLM. We provide an in-process
    # Transformers embedder, so install its lightweight engine without vLLM.
    packages = {
        "laya": ["laya==0.3.21"],
        "d1": ["transformers>=5.19,<6", "torch", "torchvision", "pillow"],
        "lfm3": ["transformers==5.22.1", "torch", "torchvision", "torchcodec", "accelerate", "pillow",
                 "librosa", "soundfile", "peft==0.21.2", "trl==1.16.0", "datasets==5.1.0"],
        "reverb": ["reverb-tts==1.0.0", "torch", "torchaudio", "soundfile"],
        "clm": ["torch>=2.6,<3", "transformers>=4.51,<6", "huggingface-hub>=0.30,<2",
                "numpy>=1.24,<3", "requests>=2.28,<3", "safetensors>=0.4,<1"],
    }[backend]
    if backend == "lfm3" and sys.platform == "darwin" and platform.machine() == "arm64":
        # Text models run in MLX on Apple Silicon (lfm3_mlx.py).
        packages = packages + ["mlx==0.32.4", "mlx-lm==0.32.2"]
    modules = {"laya": "laya", "d1": "torch, torchvision, transformers, PIL",
               "lfm3": "torch, torchvision, transformers, PIL, librosa, soundfile, peft, trl, datasets",
               "reverb": "torch, torchaudio, soundfile, reverb_tts",
               "clm": "clm, transformers"}[backend]
    signature = json.dumps([packages, "contrastive-lm==0.1.0" if backend == "clm" else "", 1])
    marker = env / "neu-ready.json"
    with setup_lock(root / (backend + ".lock")):
        if not python.exists():
            progress("Creating private " + backend + " Python environment")
            subprocess.run([base_python, "-m", "venv", str(env)], check=True)
        if not marker.exists() or marker.read_text() != signature:
            progress("Installing " + backend + " dependencies; this can take several minutes")
            # Repairs an interrupted venv/pip bootstrap as well as first setup.
            subprocess.run([str(python), "-m", "ensurepip", "--upgrade"], check=True)
            subprocess.run([str(python), "-m", "pip", "install", *packages], check=True)
            if backend == "clm":
                subprocess.run([str(python), "-m", "pip", "install", "--no-deps", "contrastive-lm==0.1.0"], check=True)
            subprocess.run([str(python), "-c", "import " + modules], check=True)
            marker.write_text(signature)
    return python


def main():
    # Usage: bootstrap.py ROOT REQUEST OUTPUT (one job), or
    #        bootstrap.py --serve ROOT BACKEND (keep-loaded worker fed via stdin).
    serve = sys.argv[1] == "--serve"
    if serve:
        root, backend = Path(sys.argv[2]), sys.argv[3]
    else:
        root, request, output = map(Path, sys.argv[1:])
        backend = json.loads(request.read_text(encoding="utf-8"))["backend"]
    if backend not in ("laya", "clm", "d1", "lfm3", "reverb"):
        raise ValueError("Unknown backend")
    os.environ["USE_TF"] = "0"
    os.environ["HF_HOME"] = os.environ.get("NEU_HF_HOME") or str(root / "huggingface")
    python = prepare(root, backend)
    worker = str(Path(__file__).with_name("worker.py"))
    args = ["--serve"] if serve else [str(request), str(output)]
    subprocess.run([str(python), worker, *args], check=True)


if __name__ == "__main__":
    main()
