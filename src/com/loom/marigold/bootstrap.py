"""First-run setup in private environments. Only the Python stdlib is needed here."""
import contextlib
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import urllib.request
import zipfile


V2_REVISION = "cc6a7031abcd59fd9e1ceff7fdd0d9687d389bc5"
UV_VERSION = "0.12.13"
V1_REQUIREMENTS = [
    "diffusers==0.38.0", "transformers==5.4.0", "accelerate==1.13.0",
    "huggingface-hub==1.8.0", "safetensors==0.8.0", "numpy==2.2.5",
    "pillow==12.1.1", "scipy==1.15.3",
]
MEDIA_REQUIREMENTS = ["psutil>=5.9,<8", "opencv-python-headless==4.13.0.92", "imageio-ffmpeg==0.6.0"]


def progress(message):
    print("NEU_PROGRESS " + message, flush=True)


def run(command, **kwargs):
    subprocess.run([str(part) for part in command], check=True, **kwargs)


def executable(env, name="python"):
    return env / ("Scripts" if os.name == "nt" else "bin") / (name + (".exe" if os.name == "nt" else ""))


def uv_platform_tag():
    machine = platform.machine().lower()
    machine = {"amd64": "x86_64", "arm64": "aarch64", "i386": "i686"}.get(machine, machine)
    system = platform.system()
    if system == "Linux":
        family = "musllinux_1_1" if platform.libc_ver()[0] == "musl" else "manylinux2014"
        return family + "_" + machine
    if system == "Darwin":
        return {"aarch64": "macosx_11_0_arm64", "x86_64": "macosx_10_12_x86_64"}.get(machine)
    if system == "Windows":
        return {"aarch64": "win_arm64", "x86_64": "win_amd64", "i686": "win32"}.get(machine)
    return None


def ensure_uv(root):
    """Extract uv's native executable from its verified wheel, without pip/venv.

    A failed Python venv bootstrap may already have left installer/bin/python but
    no pip. Reusing only the native executable also repairs that partial setup.
    """
    uv = executable(root / "installer", "uv")
    if uv.is_file():
        return uv
    progress("Downloading private uv installer (no system pip required)")
    with urllib.request.urlopen("https://pypi.org/pypi/uv/" + UV_VERSION + "/json", timeout=60) as response:
        release = json.load(response)
    tag = uv_platform_tag()
    wheel = next((item for item in release["urls"] if item["filename"].endswith(".whl")
                  and tag in item["filename"][:-4].split("-")[-1].split(".")), None)
    if wheel is None:
        raise RuntimeError("No uv installer available for " + platform.system() + "/" + platform.machine())
    uv.parent.mkdir(parents=True, exist_ok=True)
    archive = uv.parent / "uv-download.whl"
    temporary = uv.with_name("uv-download.exe" if os.name == "nt" else "uv-download")
    try:
        digest = hashlib.sha256()
        with urllib.request.urlopen(wheel["url"], timeout=60) as response, archive.open("wb") as output:
            while True:
                block = response.read(1024 * 1024)
                if not block:
                    break
                digest.update(block)
                output.write(block)
        if digest.hexdigest() != wheel["digests"]["sha256"]:
            raise RuntimeError("uv download checksum mismatch; rerun to retry")
        with zipfile.ZipFile(archive) as source:
            members = [name for name in source.namelist() if name.endswith(".data/scripts/" + uv.name)]
            if len(members) != 1:
                raise RuntimeError("uv wheel does not contain the expected native executable")
            with source.open(members[0]) as binary, temporary.open("wb") as output:
                shutil.copyfileobj(binary, output)
        temporary.chmod(0o755)
        run([temporary, "--version"])
        temporary.replace(uv)
    finally:
        archive.unlink(missing_ok=True)
        temporary.unlink(missing_ok=True)
    return uv


@contextlib.contextmanager
def setup_lock(path):
    """Released by the OS after failure/cancellation; never trust a stale lock directory."""
    with path.open("a+b") as lock:
        if os.name == "nt":
            import msvcrt
            lock.seek(0)
            lock.write(b"0")
            lock.flush()
            lock.seek(0)
            # LK_LOCK times out after ten seconds; poll for large first-run installs.
            import time
            while True:
                try:
                    msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
                    break
                except OSError:
                    time.sleep(1)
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


def download_v2(root):
    repo = root / ("marigold-v2-" + V2_REVISION)
    if (repo / "pyproject.toml").is_file():
        return repo
    archive = root / "marigold-v2.zip"
    temporary = root / "source-install"
    shutil.rmtree(temporary, ignore_errors=True)
    temporary.mkdir()
    progress("Downloading official Marigold V2 source")
    try:
        urllib.request.urlretrieve(
            "https://codeload.github.com/huawei-bayerlab/marigold-v2/zip/" + V2_REVISION, archive)
        with zipfile.ZipFile(archive) as source:
            for member in source.infolist():
                target = (temporary / member.filename).resolve()
                if not target.is_relative_to(temporary.resolve()):
                    raise ValueError("Unsafe path in source archive")
            source.extractall(temporary)
        extracted = temporary / repo.name
        if not (extracted / "pyproject.toml").is_file():
            raise RuntimeError("Incomplete Marigold V2 source archive")
        extracted.rename(repo)
    finally:
        archive.unlink(missing_ok=True)
        shutil.rmtree(temporary, ignore_errors=True)
    return repo


def ensure_environment(root, version, device="auto"):
    if version == "2" and platform.system() != "Linux":
        raise RuntimeError("Marigold V2's official backend requires Linux and an NVIDIA CUDA GPU")
    env = root / ("v1.1" if version == "1.1" else "v2")
    marker = env / "neu-setup.json"
    flavor = "native" if platform.system() == "Darwin" else (
        "cu128" if version == "2" or device == "cuda" or shutil.which("nvidia-smi") else "cpu")
    fingerprint = hashlib.sha256(json.dumps(
        [6, version, V2_REVISION, V1_REQUIREMENTS, MEDIA_REQUIREMENTS, "torch==2.10.0", flavor]
    ).encode()).hexdigest()
    if marker.is_file() and executable(env).is_file():
        if json.loads(marker.read_text()).get("fingerprint") == fingerprint:
            return executable(env)
    progress("Installing private Python 3.10 environment and Marigold " + version + " dependencies")
    uv = ensure_uv(root)
    os.environ["UV_PYTHON_INSTALL_DIR"] = str(root / "python")
    os.environ["UV_CACHE_DIR"] = str(root / "uv-cache")
    if not executable(env).exists():
        run([uv, "venv", "--python", "3.10", env])
    constraints = root / ("torch-" + version + ".txt")
    constraints.write_text("torch==2.10.0\ntorchvision==0.25.0\n")
    # uv treats --constraint as a space-delimited list, even within one argv item.
    # Use a relative filename from the runtime directory (e.g. Application Support).
    pip = [uv, "pip", "install", "--python", executable(env), "--constraint", constraints.name]
    # A prior CPU install must be replaced if the user subsequently selects CUDA.
    torch_args = ["--reinstall-package", "torch", "torch==2.10.0"]
    if version == "2":
        torch_args += ["--reinstall-package", "torchvision", "torchvision==0.25.0"]
    if flavor != "native":
        torch_args += ["--index-url", "https://download.pytorch.org/whl/" + flavor]
    run(pip + torch_args, cwd=root)
    if version == "2":
        # Fail before installing the remainder or fetching multi-GB model files.
        run([executable(env), "-c", "import torch; assert torch.cuda.is_available(), 'Marigold V2 requires a working CUDA GPU and NVIDIA driver'; assert torch.cuda.is_bf16_supported(), 'Marigold V2 requires BF16 CUDA support'"])
        repo = download_v2(root)
        run(pip + [str(repo)], cwd=root)
    else:
        run(pip + V1_REQUIREMENTS, cwd=root)
    run(pip + MEDIA_REQUIREMENTS, cwd=root)
    run([uv, "pip", "check", "--python", executable(env)], cwd=root)
    # Written only after a successful install. Interrupted installs are retryable.
    temporary = marker.with_suffix(".tmp")
    temporary.write_text(json.dumps({"fingerprint": fingerprint}))
    temporary.replace(marker)
    return executable(env)


def main():
    job_path = Path(sys.argv[1]).resolve()
    job = json.loads(job_path.read_text())
    root = Path(job["runtime"])
    root.mkdir(parents=True, exist_ok=True)
    os.environ["HF_HOME"] = os.environ.get("NEU_HF_HOME") or str(root / "huggingface")
    os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
    with setup_lock(root / "setup.lock"):
        python = ensure_environment(root, job["version"], job.get("device", "auto"))
    # Models are downloaded by the worker through the Hub's resumable cache.
    run([python, "-u", Path(__file__).with_name("worker.py"), job_path])


if __name__ == "__main__":
    main()
