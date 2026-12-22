"""Neu model worker. Preparation never imports the supplied adapter."""
import base64
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import tempfile
import time
import subprocess
import sys
import urllib.parse
import urllib.request

# Keep Python prints and native library stdout out of the control channel.
channel = os.fdopen(os.dup(1), "w", encoding="utf8")
os.dup2(2, 1)
sys.stdin.reconfigure(encoding="utf8")


def send(**fields):
    print(json.dumps(fields, allow_nan=False), file=channel, flush=True)


def progress(message):
    send(progress=str(message)[:1024])


def run(args):
    subprocess.run(args, check=True, stdin=subprocess.DEVNULL, stdout=sys.stderr)


def resolve(job):
    # Only wheel metadata, never sdists, local paths, or repository build hooks.
    result = {}
    if job.get("packages"):
        run([sys.executable, "-I", "-m", "pip", "--isolated", "--disable-pip-version-check",
             "install", "--dry-run", "--ignore-installed", "--only-binary=:all:",
             "--report", "report.json", *job["packages"]])
        report = json.loads(Path("report.json").read_text("utf8"))
        requirements = []
        for item in report["install"]:
            info = item["download_info"]
            if not info["url"].startswith("https://files.pythonhosted.org/"):
                raise ValueError("Only PyPI wheels are supported")
            digest = info["archive_info"]["hashes"]["sha256"]
            requirements.append("{name}=={version} --hash=sha256:".format(**item["metadata"]) + digest)
        result["profile"] = dict(python=".".join(map(str, sys.version_info[:2])),
                                 os={"Darwin": "macos", "Linux": "linux", "Windows": "windows"}[platform.system()],
                                 arch="arm64" if platform.machine().lower() in ("arm64", "aarch64") else "x64",
                                 requirements=sorted(requirements))
    if job.get("repo"):
        repo = job["repo"]
        url = "https://huggingface.co/api/models/" + repo + "/revision/" + job["revision"] + "?blobs=true"
        with urllib.request.build_opener(HTTPS).open(url, timeout=30) as response:
            info = json.loads(response.read(4194304))
        files = []
        by_name = {item["rfilename"]: item for item in info["siblings"]}
        for name in job["paths"]:
            entry = by_name[name]
            digest = entry.get("lfs", {}).get("sha256")
            if not digest:
                if entry["size"] > 4194304:
                    raise ValueError("Missing LFS hash for " + name)
                url = "https://huggingface.co/" + repo + "/resolve/" + info["sha"] + "/" + name
                with urllib.request.build_opener(HTTPS).open(url, timeout=30) as response:
                    data = response.read(4194305)
                if len(data) != entry["size"]:
                    raise ValueError("Size mismatch for " + name)
                digest = hashlib.sha256(data).hexdigest()
            files.append(dict(path=name, repo=repo, revision=info["sha"], sha256=digest, bytes=entry["size"]))
        result["files"] = files
    send(**result)


def interpreter(root, profile, device, offline, wheels):
    version = profile.get("python")
    if version and version != ".".join(map(str, sys.version_info[:2])):
        raise RuntimeError("Select Python " + version + " with -Dneu.python=/path/to/python")
    requirements = profile.get("requirements", [])
    if not requirements:
        if device != "cpu":
            raise RuntimeError("Provide a pinned PyTorch profile for " + device)
        return sys.executable
    key = hashlib.sha256(json.dumps([sys.version, sys.executable, profile], sort_keys=True).encode()).hexdigest()
    env = Path(root) / key
    python = env / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    ready = env / "ready"
    if not ready.is_file() or not python.is_file():
        if offline and not wheels:
            raise RuntimeError("Offline. Missing prepared environment for " + device)
        progress("Installing verified wheels for " + device)
        run([sys.executable, "-I", "-m", "venv", "--clear", str(env)])
        lock = env / "requirements.txt"
        lock.write_text("\n".join(requirements), encoding="utf8")
        pip = [str(python), "-I", "-m", "pip", "--isolated", "--disable-pip-version-check"]
        source = ["--no-index", "--find-links", wheels] if wheels else []
        run(pip + ["install", *source, "--only-binary=:all:", "--require-hashes", "-r", str(lock)])
        run(pip + ["check"])
        ready.touch()
    return str(python)


class HTTPS(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, url):
        if urllib.parse.urlparse(url).scheme != "https":
            raise ValueError("HTTPS redirect required")
        return super().redirect_request(req, fp, code, msg, headers, url)


def checksum(path):
    digest = hashlib.sha256()
    with path.open("rb") as src:
        for block in iter(lambda: src.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def fetch(item, dest, token):
    if "inline" in item:
        dest.write_bytes(base64.b64decode(item["inline"], validate=True))
        return dest.stat().st_size
    if "repo" in item:
        url = "https://huggingface.co/{repo}/resolve/{revision}/".format(**item) + item.get("file", item["path"])
    else:
        url = item["url"]
    req = urllib.request.Request(url)
    if "repo" in item and token:
        req.add_unredirected_header("Authorization", "Bearer " + token)
    offset = dest.stat().st_size if dest.is_file() else 0
    if offset:
        req.add_header("Range", "bytes=%d-" % offset)
    with urllib.request.build_opener(HTTPS).open(req, timeout=60) as source:
        if source.status != 206:
            offset = 0
        elif not source.headers.get("Content-Range", "").startswith("bytes %d-" % offset):
            raise ValueError("Unexpected partial download")
        count = 0
        last = 0
        limit = item.get("bytes", 64 * 1024**3)
        with dest.open("ab" if offset else "wb") as target:
            for block in iter(lambda: source.read(1024 * 1024), b""):
                count += len(block)
                if count + offset > limit:
                    raise ValueError("Artifact exceeded size limit")
                target.write(block)
                if time.monotonic() - last > 0.4:
                    last = time.monotonic()
                    size = count + offset
                    amount = f"{size * 100 // limit}%" if item.get("bytes") else f"{size / 1048576:.1f} MB"
                    progress(f"Downloading {item['path']}  {amount}")
        return count


def prepare(job):
    token = os.environ.pop("HF_TOKEN", None)
    folder = Path(job["folder"])
    opts = job["profiles"]
    errors = []
    for device in job["devices"]:
        try:
            python = interpreter(job["envs"], opts[device], device, job.get("offline"), job.get("wheels"))
            if device != "cpu":
                run([python, "-I", "-c", "import torch; torch.ones(1, device=%r).cpu()" % device])
            break
        except (RuntimeError, subprocess.CalledProcessError) as exc:
            errors.append(device + ": " + str(exc))
            progress(errors[-1])
    else:
        raise RuntimeError("; ".join(errors))
    local = job.get("local")
    staging = folder.with_name("." + folder.name + ".partial")
    base = Path(local) if local else folder if folder.exists() else staging
    if base.is_symlink():
        raise ValueError("Unexpected model directory link")
    if not local:
        base.mkdir(parents=True, exist_ok=True)
    files = job["files"]
    if not local and base == staging:
        required = sum(max(0, f.get("bytes", 0) - ((base / f["path"]).stat().st_size
                       if (base / f["path"]).is_file() else 0)) for f in files)
        if required > shutil.disk_usage(base).free:
            raise RuntimeError("Insufficient disk space for model")
    downloaded = 0
    for item in files:
        dest = base / item["path"]
        if dest.resolve() != base.resolve() / item["path"]:
            raise ValueError("Unexpected link in model path")
        progress("Checking " + item["path"])
        if not dest.is_file() or checksum(dest) != item["sha256"]:
            if local or base == folder:
                raise ValueError("Missing or corrupt model file: " + str(dest))
            if job.get("offline") and "inline" not in item:
                raise ValueError("Offline. Missing verified file " + item["path"])
            dest.parent.mkdir(parents=True, exist_ok=True)
            if dest.exists() and dest.stat().st_size >= item.get("bytes", 64 * 1024**3):
                dest.unlink()
            progress("Preparing " + item["path"])
            downloaded += fetch(item, dest, token)
            if checksum(dest) != item["sha256"]:
                dest.unlink()
                raise ValueError("SHA-256 mismatch for " + item["path"])
        if dest.stat().st_size != item.get("bytes", dest.stat().st_size):
            raise ValueError("Incorrect file size for " + item["path"])
    if not local:
        marker = base / "receipt.json"
        if marker.is_symlink():
            raise ValueError("Unexpected receipt link")
        receipt = json.loads(marker.read_text("utf8")) if marker.exists() else {}
        receipt["files"] = [{k: f[k] for k in ("path", "sha256")} for f in files]
        receipt.setdefault("models", {})[job["ref"]] = dict(name=job["name"], device=device)
        raw = json.dumps(receipt)
        if not marker.exists() or marker.read_text("utf8") != raw:
            with tempfile.NamedTemporaryFile(mode="w", dir=base, delete=False, encoding="utf8") as temp:
                temp.write(raw)
            Path(temp.name).replace(marker)
        if base == staging:
            base.rename(folder)
    send(python=python, device=device, folder=local or str(folder), downloaded=downloaded)


def serve(job):
    namespace = {"__name__": "neu_adapter", "__file__": str(Path.cwd() / "adapter.py")}
    for name, code in job.get("helpers", {}).items():
        path = Path(name)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(code, encoding="utf8")
    sys.path.insert(0, str(Path.cwd()))
    exec(compile(job["adapter"], "adapter.py", "exec"), namespace)
    context = dict(job["context"], progress=progress)
    model = namespace["load"](context)
    send(ready=True)
    try:
        for line in sys.stdin:
            request = json.loads(line)
            if request.get("stop"):
                break
            ctx = dict(context, output=request["output"])
            result = namespace["infer"](model, job["task"], request["inputs"], ctx)
            send(id=request["id"], outputs=result)
    finally:
        if "unload" in namespace:
            namespace["unload"](model)


try:
    request = json.loads(sys.stdin.readline())
    if request["mode"] == "resolve":
        resolve(request)
    elif request["mode"] == "prepare":
        prepare(request)
    else:
        serve(request)
except Exception as exc:
    send(error=(type(exc).__name__ + ": " + str(exc))[:4096])
    sys.exit(1)
