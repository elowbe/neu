<img width="1920" height="1080" alt="Neu-Showcase-Cover" src="https://github.com/user-attachments/assets/9d6694ed-ae92-4527-b1c0-8cce7f24ec00" />

# Neu

Neu is a desktop editor for visual programs. Connect nodes to process text, images, audio or video, run a `.neu` graph, or package it as a Java application. This repository combines the Neu editor, JInteractive UI and Loom runtime in one Maven project.

## Download and update

Open **Releases** on this repository and choose the **Latest** stable release. Download the ZIP ending in `macos-arm64` (Apple Silicon), `macos-x64` (Intel), `windows-x64` or `linux-x64`. Extract the entire ZIP into a writable folder. Open `Neu.app` on macOS, `Neu/Neu.exe` on Windows or `Neu/bin/Neu` on Linux. Each ZIP includes Java. These builds have no publisher certificate or Apple notarization, so your operating system may warn you.

If you have an older installation without **Help → Check for Updates**, install a release ZIP once. Desktop releases check GitHub shortly after startup and every six hours. **Stable only** is the default, even after installing a nightly ZIP. Choose **Help → Update Settings → Include Nightlies** for preview builds, or **Help → Check for Updates** to check now. Neu asks before downloading and restarting. Save all tabs and stop running graphs first. Switching back to stable waits for a newer stable build.

Extract Neu into its own folder and keep projects and data outside it. Updating replaces the entire app. Neu stops if it finds extra items at the top of the app folder. If you previously used a different data folder, choose **File → Change Neu Folder** to reuse a trusted folder. No files are migrated automatically.

Maintainers can [set up GitHub releases](RELEASING.md) for nightly builds and manual stable releases.

## Build and run

Install a **JDK 21** and **Maven 3.9**. The media tests also need **FFmpeg** with libx264 and **ffprobe** on `PATH`. Run these commands from the repository root. Check that `mvn -version` reports Java 21. The first build downloads dependencies from Maven Central.

```sh
mvn -version
mvn clean verify
java -jar target/neu.jar
```

`verify` runs the tests and builds the desktop application. Keep `target/neu.jar` and the adjacent `target/lib/` directory together when moving it. The default build needs no sibling projects, privately installed artifacts, API keys or models. Launching the editor requires a graphical desktop.

### Try the example

1. Choose **File → Open** and select [examples/hello.neu](examples/hello.neu).
2. Click **Run** or choose **Edit → Run**. The Text node sends `Hello from Neu` to the Console node. Look in the terminal where you launched Neu.
3. Change the text and run it again. Use **File → Save As** to keep your own copy.

For a larger program, choose **Project → New Project**. Neu creates `project.json`, an entry graph at `src/main.neu`, `lib/` for modules, `res/` for resources and `bin/` for builds. **Project → Run Project** runs the entry graph. **Project → Build Project** creates an application. Test exported graphs with the tools and native libraries their nodes use.

## Subagents

Use **Subagents** in the Agent header to choose a model for delegated tasks. **Same as parent** follows the main picker. You can also pin any model from the same list, including Ollama and local models. Neu remembers the choice for future messages. The subagent uses its model group’s thinking setting and the chat’s Claude profile when applicable.

Ask the agent to delegate, for example, “Have two subagents inspect the input graph and the rendering module separately, then summarize their findings.” The agent can start up to four subagents at once with `spawn_subagent` and collect their replies with `wait_subagent`. Each sees its assignment, project context, shared graph and enabled tools. The parent’s chat history stays with the parent. Subagents cannot delegate again.

The parent can limit each subagent at launch. Ask for a scope in plain language, such as “Have one subagent inspect the graph using only get_graph and another look up ComfyUI node schemas without running a workflow.” Click **Access** on a subagent card to see its granted tools grouped by server, including tools it has never called. **Back to log** restores your reading position. Saved chats keep the original grant.

The parent can call `list_subagent_tools` to look up server names and exact tool aliases. The `neu` group includes the editor, file and web tools and custom .neu graph tools. ComfyUI, Blender and configured MCP servers are separate groups. On `spawn_subagent`, use `allow_servers` and `allow_tools` to narrow access, and `deny_servers` and `deny_tools` to exclude specific entries. Both allowlists must match when supplied. Exclusions always win. Omitting all filters inherits enabled tools. An empty allowlist grants no tools. Unknown names fail the request.

These permissions control MCP calls. An allowed tool can still perform its normal operations, including running code or changing the shared graph. Grant only the tools the task needs.

Each subagent gets a collapsed card in the chat showing its assignment, model, status and elapsed time. Expand it to follow messages, inspect tool inputs and outputs, and open attachments. Long logs scroll independently and use up to half the visible chat height, capped at 360 pixels. The timer stops when the task ends. **Stop** on a card cancels only that subagent. Stopping or finishing the parent turn cancels all unfinished subagents. Saved chats retain the child transcripts and durations. As in the main chat, thinking is visible during the session when the provider shares it and is omitted from saved history.

## Agent statistics

Open **Settings → Artificial Intelligence → Statistics**. **Usage** shows today, the last 7 or 30 calendar days, or all recorded activity. It counts the agent, subagents and graph chats running in Neu. Model rows show generated tokens, total input, cache reads and writes, and estimated cost. **MCP servers** shows calls to the built-in ComfyUI and Blender servers alongside the HTTP and stdio servers you added. **Agent tools (.neu)** counts runs of the graphs you added in **Agent Tools**. Each table shows calls, failures, success rates and average duration. Both totals exclude Neu’s internal server, CLI tools and connection tests.

Neu stores daily counters and the latest quota readings in `agent-stats.sqlite` in its data folder. Collection starts with new activity. Interrupted requests can lack final token counts. The database contains model, tool and server names, tool IDs and graph filenames, counters, costs, profile identifiers and quota metadata. It excludes prompts, replies, tool arguments, results and login credentials. Statistics stay on this computer. To clear the data, quit Neu and remove that database.

Estimates use the standard base token prices published by [OpenAI](https://developers.openai.com/api/docs/pricing?latest-pricing=standard&latest-pricing-expanded=true) and [Anthropic](https://platform.claude.com/docs/en/about-claude/pricing), checked December 28, 2026. Neu accounts for cached tokens, assumes short cache writes when duration is unknown and saves the estimate at collection time. A turn can span several requests, so Neu uses base rates without long-context, speed, plan or tool charges. Local and Ollama inference are treated as zero API cost. Unknown prices appear as **Unpriced** and are excluded from the total.

**Limits** checks OpenAI through Codex and each Claude Code profile when you open the tab and every minute while it stays visible. **Refresh** checks immediately. The installed clients use their own logins to request account limits. Neu sends no prompt, starts no model turn and uploads no local statistics. Configure named profiles in **Settings → Artificial Intelligence → Claude Code**.

The bars show the percentage left, the age of each reading and any reset countdown. Each account determines which windows are available. When a check fails, Neu labels cached readings and excludes expired values from averages. If a provider does not report limits, check your CLI version and login. Claude Code’s usage query is experimental.

## MCP servers for the AI agent

Open **Settings → Artificial Intelligence → MCP Servers**. Select **+ Stdio** for a local program or **+ HTTP** for a Streamable HTTP endpoint. Choose a unique name such as `docs`, enter the connection details, then click **Test connection** and **Save**. The test starts the program or contacts the endpoint and reports how many tools it found. Only add trusted servers. Local programs run with your permissions and the agent can call enabled tools without asking first.

- **Stdio** takes an executable and a JSON array of arguments. For a server launched with `python3 "/path to/server.py"`, enter `python3` as the command and `["/path to/server.py"]` as the arguments. You can also set a working directory and an environment object such as `{"API_KEY":"${DOCS_KEY}"}`.
- **HTTP** takes a URL such as `http://127.0.0.1:8000/mcp` and optional headers such as `{"Authorization":"Bearer ${DOCS_KEY}"}`. Use HTTPS for remote credentials.
- **ComfyUI** is built in and enabled by default. Set the server URL under **Artificial Intelligence → ComfyUI** (default `http://localhost:8188`). The agent can browse models with `comfyui_models` and inspect installed nodes with `comfyui_nodes`. The adapter connects on demand. Disabling it hides its tools. If you already have a server named `comfyui`, Neu keeps that configuration.
- **Blender** is built in and enabled by default. Open Blender 5.1 or later and start Blender Lab’s MCP add-on. Blank host and port fields use `BLENDER_MCP_HOST` and `BLENDER_MCP_PORT`, defaulting to `127.0.0.1:9876`. Renders and exports need Blender on the same computer. Uncheck **Enabled** to stop Neu probing Blender and hide its tools.

Neu stores profiles in the app data folder’s `settings.json` under `mcp_servers`. Literal values are plain text. Use `${VARIABLE}` in headers and environment values to reference **Settings → Environment Variables** or the system environment. Changes apply to the next message in any tab. Each message gets its own connections, which close when the run ends or stops. Claude Code, Codex, Ollama and the local model see tools through Neu, with names such as `docs__search`. Blender keeps its existing `blender_*` names. Unavailable servers do not block the remaining tools.

### Build a ComfyUI workflow in Neu

Try “Build a text-to-image workflow using an installed checkpoint, add it as an Auto ComfyUI node, and wire the prompt to a Text node. Leave it ready to run.”

The agent uses `comfyui_create_workflow` to check the structure of an API prompt or exported ComfyUI workflow and keep the JSON in the current chat. It passes the resulting `workflow_ref` to `comfyui_add_node`, which embeds a copy in the graph and returns the new node ID and terminal names. Save the graph to keep the workflow. You can edit its inputs, connect other nodes, or undo the insertion.

Creating and adding a workflow do not submit a generation job. To test the workflow separately, the agent can call `comfyui_run` with the same reference. Both `comfyui_run` and `comfyui_add_node` also accept inline workflow JSON. Use `save_tool_output` with the workflow reference to export the JSON. Running the workflow requires ComfyUI and the models and nodes it uses.

## Model modules

Use **Project → Model Modules** to create, import and test a self-contained inference module, or give the agent a public GitHub link and a sample task. Each generated `.neu` file embeds the adapter and setup instructions. In projects, modules go under `src/ai/`. Try the [Iris classifier](examples/iris.neu) or see the [authoring and verification guide](src/com/loom/modelmodules/README.md) for Python setup, dependency locks, local models and headless use.

Neu automatically sends new model code and its manifest to your selected AI model for review. Approved versions run without a click. Open **Settings → General → Code Execution** to ask first, restrict review to Neu’s built-in local model, manage remembered approvals or block model execution.

For exports, open **Build → Model Security**. Neu reviews embedded modules at build time by default. Select **Bundle dependencies** and **Bundle model weights** for offline setup on the build machine’s OS and architecture. See [exporting model apps](src/com/loom/modelmodules/README.md#exporting-model-apps) for prerequisites, approval modes and container support.

## Testing

| Command | What it checks |
| --- | --- |
| `mvn test` | Headless editor, UI, graph runtime, project and local HTTP tests |
| `mvn clean verify` | Also loads the example through the packaged editor and verifies the exported graph’s output in a separate JVM |
| `mvn -Pextended-tests clean verify` | Adds media processing, command-line integrations and Python worker tests |

The tests use temporary data folders and local loopback servers. The extended suite also expects a POSIX shell, Python 3, Git and curl on `PATH`. Run it as a regular user. Live model inference and third-party accounts are separate from these tests. The [System One](src/com/loom/systemone/README.md#verification) and [Marigold](src/com/loom/marigold/README.md#verification) guides cover the Python suites.

## Configuration

- **App data** defaults to `~/Library/Application Support/Neu` on macOS, `%APPDATA%\Neu` on Windows and `$XDG_DATA_HOME/neu` or `~/.local/share/neu` on Linux. Set `NEU_HOME` or use `java -Dapp.dir=/absolute/path -jar target/neu.jar`. The JVM option takes precedence. To try the build separately, use an empty directory. Startup leaves files in the working directory alone.
- **Graphics** uses Vulkan when available and falls back to Java2D. For graphics issues, try `java -Djinteractive.renderer=java2d -Dloom.gpu=false -jar target/neu.jar`. This selects Java2D for the editor and disables Loom Vulkan compute.
- **Native libraries** are selected at build time for Apple Silicon or Intel macOS, Windows x64 and Linux x64. Build on the system where you plan to run Neu. The desktop launch was tested on Apple Silicon macOS.
- **Optional nodes** can require external programs, credentials, Python environments or large model downloads. Configure those only when using the relevant nodes.

## Running graphs safely

Treat graphs and custom Groovy nodes as executable code. They can read and write files, start processes, install software and contact network services with your permissions. Review them before opening or running them. Keep credentials outside graphs and inspect project resources before sharing an export.

HTTP server nodes bind to `127.0.0.1` by default and allow same-origin browser requests. To allow one additional origin, set `-Dneu.http.origin=https://example.org` before `-jar`. Set `-Dneu.http.bind` only when you intend to expose a listener. Generated containers bind inside the container to allow port publishing. Request bodies are limited to 16 MiB. HTTPS clients verify certificates, and creating a local certificate leaves the system trust store unchanged.

## Source layout

| Path | Contents |
| --- | --- |
| [src/com/neoloom](src/com/neoloom) and [src/clovis](src/clovis) | Desktop editor, projects, builds, integrations and guided tutorials |
| [src/com/jinteractive](src/com/jinteractive) | Windowing, UI components, rendering and media |
| [src/com/loom](src/com/loom) | Graph execution, [nodes](src/com/loom/graph/nodes), workers and compute shaders |
| [res](res) and [benchmarks.json](benchmarks.json) | Desktop resources, examples for the assistant and benchmark definitions |
| [test](test) | Java and Python tests and local fixtures |

## License

The [MIT License](LICENSE) covers the Neu source code, including JInteractive and the Loom runtime. It permits commercial use, modification, redistribution and sale, including in closed-source products. Elowbe Software LLC retains copyright in its original work. Include the copyright and permission notices with every copy or substantial portion of the software.

The desktop and exported application JARs include the notices in `META-INF/neu/`. Third-party components keep their own licenses. The bundled Space Mono and Geist Mono fonts have separate [copyright notices and license terms](res/OFL.txt).

## Trademarks and forks

The MIT license grants no rights to Elowbe’s names, logos or branding. For a public fork or a redistributed build, choose your own name and artwork and clearly identify your project as unofficial. The [trademark policy](TRADEMARK.md) lists the brand assets and gives an example of how to credit Neu.

### Building a fork

Source builds and exported graphs do not check GitHub for editor updates. To update a source build, rebuild from your chosen revision and replace the JAR and its `lib/` folder together. Add trusted local graphs through **Settings → Tools**. The release workflow takes its update repository from the GitHub repository running the workflow.

Set your own `<name>`, `<groupId>` and `<artifactId>` in [pom.xml](pom.xml), replace the brand assets in [res](res/) and run `mvn clean verify`. The name determines the window title, default data folder and environment override. For example, `Example Studio` uses `EXAMPLE_STUDIO_HOME`. Exported graphs inherit that build’s data folder. Default native package identifiers start with the Maven group and artifact IDs. Set your own icon, identifier and vendor in Build Settings when publishing an app.

A fresh installation starts with its own settings. Copy only projects and tools you trust. Pointing different builds at the same folder shares credentials, settings and executable custom nodes. A separate folder does not sandbox a graph or hide credentials inherited from the shell.
