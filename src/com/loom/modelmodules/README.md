# Model modules

A model module is a regular `.neu` graph with named terminals and a Model Task node. Each file contains its own Python adapter, helper sources, model file list, dependency locks and defaults. You can copy one inference file between projects, run it as a standalone graph or embed it in an exported application. No project resources, neighboring modules or Git checkout are required.

Neu still needs a compatible Python interpreter. The default is `python3` on macOS and Linux or `python` on Windows. Choose another with `-Dneu.python=/absolute/path/to/python`. The example needs Python 3.9 or later. Installing third-party wheels requires Python with venv and pip. Resolving new locks needs pip with dry-run and report support.

## Try it

1. Open **Project → Model Modules** inside Neu. Use **Open folder** for a package directory. The editable example is a linear classifier with small embedded weights. For an example that downloads its model data, choose **Open file** and open [iris.neu](../../../../examples/iris.neu).
2. Click **Validate** to check the definition and compatible profiles. Click **Test**. Neu automatically reviews the package using your selected AI model. If a decision is needed, review the Python and downloads in the same window and choose how to proceed. Escape dismisses the active picker or review and returns to the editor. The Iris example uses a one-nearest-neighbor classifier over four measurements in centimeters. Its default output is `setosa`. Enter `{"petal-length":5.9,"petal-width":2.1}` under **Inputs** and `{"label":"virginica"}` under **Expected**, then rerun.
3. Click **Generate**. In a project, the inference file appears under `src/ai/<id>/<task>.neu`. Standalone graphs use their own submodule folder. Existing folders are preserved by giving new versions a digest suffix. To edit a definition, import a generated file. Generating again creates fresh wrappers and leaves any manual wiring in the original graph alone.
4. Use the module from another graph. For example, MagicHand can add the Iris classifier with `createmodule "submodule:ai/iris/classify"`. Connect the output to a Console node. For repeated runs choose **keep-loaded**, then use **Settings → Local Models** or pass `model-ref` to Unload Local Model.

You can also ask the agent to turn a public GitHub project into a module. Include the repository link, desired task and a sample input or expected result if available. The agent reads a pinned revision, interprets the inference API, writes the adapter, tests a private draft and publishes it after a successful run. Use **Ask first** to review third-party code yourself before the first test. A project can require unsupported native builds, unavailable weights or an accelerator. The agent should report these limitations and which profile actually ran.

## Author a package

Start from the example in the editor or run `ModelCli example` below. The manifest and Python source can also be supplied as a directory with `model.json` and `adapter.py`. Optional `locks/cpu.json`, `locks/mps.json` and `locks/cuda.json` override individual profile objects. Everything needed at runtime is embedded during generation. The complete definition has a 1 MiB limit.

- Set `schema` to 1, provide lowercase slugs for `id` and `task`, and set `version`, `license` and `weightsLicense`. For upstream code, record `source` and a full 40-character `commit`. These are provenance fields. Neu does not automatically execute or install a repository.
- Declare `inputs` and `outputs` as arrays of `{"name":"threshold","type":"number","default":0.5,"min":0,"max":1}`. Names are stable wiring labels. Types are `string`, `number`, `boolean`, `json` (object) and `image`. Use `integer:true` for integer parameters. Image inputs arrive as local PNG paths. Return PNG files in the request's output directory. Use strings for text or JSON objects for richer results. Do not reuse built-in names such as `device`, `variant`, `keep-loaded`, `status`, `sync` or `error`.
- Set `variants` to an object mapping checkpoint names to file arrays. The first name alphabetically is the default. For every shard, config and tokenizer, provide a relative `path`, lowercase hex `sha256`, optional `bytes`, and one source. Use `url` for HTTPS, `inline` for small base64 data, or `repo` and `revision` for a pinned Hugging Face model with optional `file` if the remote path differs. Use an empty array for a model without external files.
- Set `profiles` to a map by device. `{"cpu":{}}` runs with the Python standard library. Each profile may specify `os` (`linux`, `macos`, `windows`), `arch` (`x64`, `arm64`), `python` (major.minor), `precision` and `requirements` (hash-locked PyPI wheels including all transitive dependencies). A device may have an array of profiles. Neu uses the first matching OS and architecture. Resolve wheel locks separately on each supported target. Auto tries compatible CUDA, MPS and CPU profiles in order. Accelerated profiles must include PyTorch and pass a device operation before the model download. Explicit devices never fall back.
- Set `companions:true` to emit independent Prepare and Load modules. Prepare installs dependencies and verifies files, returning `model-folder` and `downloaded-bytes`. Load prewarms a worker. The main inference module handles both actions automatically. Connect sync terminals when ordering separate operations.

The `adapter` field contains Python source. Optional `helpers` maps relative `.py` paths to additional source. A small adapter might look like this.

```python
from pathlib import Path

def load(ctx):
    return float((Path(ctx["folder"]) / "weight.txt").read_text())

def infer(model, task, inputs, ctx):
    ctx["progress"]("Scoring")
    return {"score": model * inputs["value"]}
```

The context contains `folder`, `device`, `precision`, `variant` and `progress`. Inference adds `output`, a temporary directory removed after results are decoded. Implement `unload(model)` for optional cleanup. Workers handle one request at a time. Cancellation can terminate the process, so avoid depending on cleanup hooks for durable state.

## Storage, trust and headless use

Private environments live under Neu app data in `model-runtime/envs`. Verified files follow Model Storage in `model-modules/`. Partial files are staged separately. Use `-Dneu.model.offline=true` to require cached environments and weights. Bind an existing verified folder with `-Dneu.model.folder.<id>.<variant>=/absolute/path`. Neu will not move that folder. Gated Hugging Face downloads can use a local `HF_TOKEN` environment variable. Never save tokens or signed URLs in a graph.

Python runs with your account's permissions. Environment isolation prevents dependency conflicts and does not sandbox the code. Review adapters, helper files, dependencies and weight sources. Offline mode governs Neu's installer and does not block arbitrary adapter networking.

## Choosing who reviews edits

Open **Settings → General → Code Execution**. These settings govern Python model modules in Neu, including tests from the editor and agent, and runs from graphs and submodules. Other executable graph nodes and scripts have their own behavior.

| Policy | Behavior |
| --- | --- |
| **Agent review** (default) | Neu sends unapproved modules to the selected AI model for a separate review. Explicitly approved code runs automatically. A changed package, reviewer or execution plan needs a fresh review. |
| **Ask first** | Neu shows the in-window prompt before reviewing new code. You can still choose agent review for a module. |
| **Block execution** | Neu prevents new model runs and package resolution, including for trusted modules. Already running models continue. |

**Allow external review providers** is on by default. The selected provider can receive the full definition, including Python, helper files, defaults, inline data and download URLs. Review uses a separate turn without the authoring conversation or Neu tools. Turn this option off to limit review to Neu’s built-in local model. If another provider is selected, Neu asks you directly. Keep credentials and private data out of packages. Neu checks for common credential patterns before sending a request, but the check can miss secrets.

**Review downloads and dependencies myself** sends unapproved packages with declared external files or Python dependencies straight to you. This includes cached files. **Remember approvals** allows session and project grants and reuses agent decisions for unchanged versions. Turning it off ignores stored grants and reviews each run. **Clear approvals** immediately removes remembered approvals across all projects without changing the selected policy. Use **Project → Model Modules → Reset trust** for the current project or standalone graph.

Neu requests manual review for sensitive operations, large packages, missing reviewers, unclear answers, errors and timeouts. Read the reason at the top of the dialog. Enter, Escape and closing the dialog decline execution. The default confirmation is **Trust once**. With remembered approvals enabled, **Session** allows code edits to this module ID in the current project or graph for this Neu session. **Project** trusts all modules in the saved project with the same declared dependencies, sources and execution plan across restarts. Changing the security settings clears in-memory decisions. Project grants stay under `model-trust/` in Neu’s data folder and do not travel with copied projects or exports.

Use session and project trust only with authors you trust. Both allow arbitrary Python edits. Neu checks declared profiles, package locks, weight files, source revision, interpreter, device selection, variant and model folder. Python can still access the network or files outside the declared plan. Agent review can miss risks and provides no sandbox.

## Exporting model apps

Open **Build → Model Security** for a project or a single graph. Choose **Back to build** and then **Build** to save the preferences with the document. The export reads model definitions from the entry graph and its embedded modules. Files elsewhere in the project do not grant execution rights.

| Choice | What happens |
| --- | --- |
| **Review at build time** | Neu checks each distinct model definition once per build using the current Code Execution policy. Uncertain reviews require your decision in Neu. Declining stops the build. |
| **Developer-approved execution** | The default for the build window. A successful build review covers the exact adapter, helpers, variants and dependency profiles for the release. Users can run it without an agent or a trust prompt. |
| **Require user approval** | The app asks in its own window before running model code. A headless launch needs the explicit key described below. You can turn off build review when both bundle options are off. |
| **Bundle dependencies** | Use a uv-managed CPython and include pinned wheels for matching profiles. The first launch installs from these local wheels. Later launches reuse the environment. |
| **Bundle model weights** | Package every declared variant after verification. Matching files are stored once by SHA-256. Check licenses and redistribution restrictions before shipping. |
| **Download on first use** | The default for external weights. The app displays progress during setup, verifies files and reuses them from Model Storage. Inline data always travels with the graph. |

For an offline desktop app, choose developer approval and both bundle options, then build a native target. The build computer needs `uv` on PATH or `UV_CLI_PATH` set to its executable. Neu finds or installs the requested managed Python version, defaulting to 3.12. Matching profiles must use one Python minor version. Build with network access for pinned wheels and missing files. Supply any required download credentials to the builder separately. The runtime extracts files to writable app data. Allow room for the package, extracted models and Python environment.

Bundled Python targets the builder’s OS and CPU, including when distributed as a JAR. Make a separate build on each target platform. A JAR still needs Java 21. With dependency bundling off, provide compatible Python, venv and pip on the target. The default container base installs these for model applications. Custom bases must supply them or use a matching Linux bundle. Device drivers and external services used by custom adapters remain application requirements.

The build signs an internal manifest covering the graph, worker, module digests and bundled files. Neu verifies it at startup and checks assets before use. Editor session grants and project trust never become release approvals. Interpreter and model folder overrides require separate approval. The verification key travels inside the app, so sign the finished application separately to establish publisher identity and protect against wholesale replacement. Python runs with the user's permissions. Review third-party adapters carefully.

## Running without a window

A windowless run without developer approval requires an explicit key for the exact definition and execution plan. After packaging Neu, run the following from the repository root. Use the same interpreter and device selection when inspecting and running. Only supply the approval key after reviewing the definition. A comma-separated list can authorize multiple reviewed plans for an exported app.

```sh
java -cp target/neu.jar com.loom.modelmodules.ModelCli example
java -cp target/neu.jar com.loom.modelmodules.ModelCli inspect examples/iris.neu
java -Dneu.model.approve=REVIEWED_KEY -cp target/neu.jar com.loom.modelmodules.ModelCli test examples/iris.neu '{}' '{"label":"setosa"}'
java -cp target/neu.jar com.loom.modelmodules.ModelCli generate examples/iris.neu /path/to/project/src
java -cp target/neu.jar com.loom.modelmodules.ModelCli resolve '{"packages":["pillow==11.2.1"]}'
java -cp target/neu.jar com.loom.modelmodules.ModelCli resolve '{"repo":"openai/clip-vit-base-patch32","paths":["config.json"]}'
```

Resolution downloads metadata and may download entire wheels. Copy the returned `profile` or `files` into the corresponding device or variant. Source builds, arbitrary install commands and private package indexes are outside the built-in resolver.

## Verification

Run `mvn -Pextended-tests -Dtest=ModelModuleTest,ModelModuleMcpToolsTest test` for Python workers, crash recovery, serialization, export and agent tools. Adding `-Dneu.test.liveModel=true` contacts GitHub and PyPI for pinned Iris data and a private Pillow image test. Run `mvn -Pextended-tests -Dtest=ModelExportTest -Dneu.test.portableModel=true test` with uv and PyPI access to check two offline launches with a pinned dependency and no Python on PATH. On macOS add `-Dneu.test.nativeModel=true` to exercise a jpackage app image. The manual **Model module portability** workflow exercises CPU execution on the four desktop targets. GPU compatibility requires testing each package on the appropriate hardware.
