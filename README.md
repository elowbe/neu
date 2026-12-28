<img width="1920" height="1080" alt="Neu node graph editor" src="https://github.com/user-attachments/assets/9d6694ed-ae92-4527-b1c0-8cce7f24ec00" />

# Neu

Neu is an integrated development environment (IDE) for building programs with node graphs. Each node does one job, and the wires between nodes carry data from one step to the next.

For example, **Read Image → Resize Image → Write File** saves a resized copy of a picture.

[Download Neu](https://github.com/elowbe/neu/releases/latest) · [Getting started](#getting-started) · [Build from source](#build-neu-from-source)

## Features

- **Visual programming** — Search hundreds of built-in nodes, run your graph, and check it for errors.
- **Automation** — Process files, transform text and JSON, call APIs, or run a web server.
- **Media** — Edit images, audio, and video. Apply shaders and preview 3D models.
- **Apps and games** — Build windows with buttons, sliders, and interactive canvases. Add keyboard or [controller input](INPUT.md).
- **Projects** — Reuse graphs as modules, manage libraries, and track changes with Git.
- **Scripting** — Add custom logic with Python or Groovy.
- **AI workflows** — Run [model modules](src/com/loom/modelmodules/README.md) or import a ComfyUI workflow as a node.
- **Optional AI assistant** — Ask a local or cloud model to explain or edit your graph. Delegate tasks to subagents and track estimated costs.
- **Agent tools** — Give the assistant access to Blender, other MCP tools, or your own graphs.
- **Export** — Package your work as a Java application, a desktop app, or a container image.

## Getting started

### Install Neu

Download the ZIP for your computer from the [latest stable release](https://github.com/elowbe/neu/releases/latest). Java is included.

| Computer | ZIP ending | Open after extracting |
| --- | --- | --- |
| Mac with Apple silicon | `macos-arm64.zip` | `Neu.app` |
| Mac with Intel | `macos-x64.zip` | `Neu.app` |
| Windows x64 | `windows-x64.zip` | `Neu/Neu.exe` |
| Linux x64 | `linux-x64.zip` | `Neu/bin/Neu` |

Extract the whole ZIP into its own writable folder. Keep projects outside that folder because updates replace the app.

Your computer may show a security warning. The Mac build isn’t notarized, and the Windows build is unsigned.

### Set up the AI assistant (optional)

Neu’s AI assistant uses locally installed command-line tools for Anthropic and OpenAI models.

1. Follow the [Claude Code setup guide](https://code.claude.com/docs/en/quickstart) or the [OpenAI Codex CLI setup guide](https://learn.chatgpt.com/docs/codex/cli) to install the tool and sign in.
2. Open the **Agent** panel in Neu and choose a model from that provider.

## Build Neu from source

Install **JDK 21** and **Maven 3.9**, then clone the repository.

```sh
git clone https://github.com/elowbe/neu.git
cd neu
```

### Quick build without tests

```sh
mvn -DskipTests package && java -jar target/neu.jar
```

### Full build with tests

The media tests require **FFmpeg** with `libx264` and **ffprobe** on your `PATH`.

```sh
mvn clean verify && java -jar target/neu.jar
```

Both builds create `target/neu.jar`. If you move the JAR, keep `target/lib/` beside it.

### Build for distribution

The JDK’s `jpackage` tool bundles Neu, Java, and Neu’s libraries for your current platform. On Windows, use Git Bash.

```sh
mvn -DskipTests clean package
mkdir target/input
cp -R target/neu.jar target/lib target/input/
jpackage --type app-image --name Neu --input target/input \
  --main-jar neu.jar --dest target/dist --resource-dir res
```

On macOS, add `--java-options "--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED"` to the `jpackage` command for trackpad zoom.

Share `target/dist/Neu.app` on macOS or the **entire** `target/dist/Neu/` folder on Windows and Linux. You don’t need to ship `target/lib/` separately.

For release ZIPs with automatic updates, see the [release guide](RELEASING.md).

## FAQ

### Do I need to know how to code?

You can build a complete program with the built-in nodes. Scripts are optional.

### Can I use Neu offline?

Yes. The editor and local graphs work without an account or API key. Some nodes need an online service, a model download, or extra software.

### When do I need a project?

A single `.neu` file is enough to get started. Choose **Project → New Project** to keep several graphs, libraries, and resources together.

### Can I share an app with someone who doesn’t have Neu?

Yes. Choose **Build → Build Executable** for a single graph or **Build → Build Project** for a project. Let people know which tools or models they need to install.

### Is it safe to open a graph someone sent me?

Only open graphs you trust. They can read and change files, run commands, and access the network with your permissions.

### How do I update Neu?

Choose **Help → Check for Updates**. If you built Neu from source, pull the latest changes and rebuild.

## License

Neu’s source code is available under the [MIT License](LICENSE). The Neu name and artwork are covered by the [trademark policy](TRADEMARK.md). Third-party components, including the [bundled fonts](res/OFL.txt), have their own licenses.
