package clovis;

import java.awt.Graphics2D;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.AIChatDisplay;
import com.neoloom.gui.NeuUI;
import com.neoloom.gui.ProjectPanelDisplay;
import com.neoloom.gui.SettingsDisplay;
import com.neoloom.main.Neu;

import clovis.AgentCliCheck.Tool;
import clovis.GuidedTutorialDisplay.Content;
import clovis.GuidedTutorialDisplay.Step;
import clovis.GuidedTutorialDisplay.Target;

/** Tours use the existing workspace. They never need a practice graph or a saved project. */
final class WorkspaceTour {
	static final String CLI_ID = "agent-cli-setup";
	static final String PROFILES_ID = "claude-code-profiles";

	private final Neu neu;
	private final AIChatDisplay agent;
	private final boolean agentWasOpen;
	private final AgentCliCheck claude = new AgentCliCheck(Tool.CLAUDE);
	private final AgentCliCheck codex = new AgentCliCheck(Tool.CODEX);
	private SettingsDisplay settings;
	private ProjectExample example;

	WorkspaceTour(Neu neu) {
		this.neu = neu;
		agent = neu.getAiChatDisplay();
		agentWasOpen = agent.isPanelOpen();
	}

	List<Step> tour() {
		claude.refresh();
		codex.refresh();
		return List.of(
				new Step("Welcome to Neu. I’m Clovis.",
						"Let’s explore your workspace and check your optional AI tools. Use Next and Back or the arrow keys. Press Esc to leave at any time. Replay this from Help → Take the Clovis Tour.",
						null, this::workspace),
				new Step("Build a graph",
						"Press Ctrl+Space on the canvas to find a node. Try Alert. Drag a wire from an output on the right to an input on the left. This tab’s play button runs the graph and becomes Stop while it runs.",
						neu::getRunControlTarget, this::workspace),
				projectStep(),
				new Step("Meet the AI agent",
						"Use the brain tab or " + NeuUI.shortcut("I") + " to show the agent. Each graph tab has its own conversation. Try asking “Explain the inputs in this graph before making any changes.”",
						neu::getAgentToggleTarget, this::workspace),
				modelStep(),
				setting("Tune the agent’s responses",
						"In Edit → Settings → AI Agent, choose a thinking level for each provider. Use Custom instructions for preferences you want applied to every chat. Changes take effect on the next message. This preview won’t change your settings.",
						"ai.agent", "AI Agent • Thinking level"),
				setting("Connect ComfyUI",
						"For image and video workflows, start ComfyUI and open its address in a browser. Enter that base URL here, often http://localhost:8188. Save, then use Edit → Import ComfyUI Workflow to load a JSON file.",
						"ai.comfyui", "ComfyUI • Server URL"),
				setting("Set up Ollama",
						"Install Ollama from ollama.com and start the app. Pull a local model in a terminal. Use http://localhost:11434 for a local server, then Save. Reopen the agent’s model picker to see your Ollama models.",
						"ai.ollama", "Ollama • Server URL", "ollama pull llama3.2:1b"),
				cliStep(claude, Tool.CLAUDE), cliStep(codex, Tool.CODEX),
				setting("Use environment variables and API keys",
						"In Edit → Settings → Environment Variables, use + Add to save a URL or API key. On an Environment Variable node, set variableName to DEMO_API_KEY. Check exists, then wire value to the API input. Keep keys out of chat and Alerts.",
						"runtime.environment", "Environment Variables • Example settings"),
				setting("Keep Claude logins separate",
						"In Claude Code, Add config pairs a label with an existing CLAUDE_CONFIG_DIR folder. The Claude Code profiles tutorial shows how to create the folder and sign in with an environment variable.",
						"ai.claude", "Claude Code • Add config"),
				new Step("Build your first graph",
						"Start with Hello World, then connect two numbers. Later lessons build submodules, shaders and web servers. Help → Tutorials keeps track of your progress. You can skip any optional setup.",
						null, this::workspace));
	}

	List<Step> cliSetup() {
		claude.refresh();
		codex.refresh();
		return List.of(modelStep(), cliStep(claude, Tool.CLAUDE), cliStep(codex, Tool.CODEX), pathsStep(),
				new Step("Test a signed-in model",
						"Pick the provider in the agent and ask it to explain a node. If the version check passed but sign-in fails, open the provider’s command in a terminal and complete its login prompts.",
						() -> picker(false), this::showAgent));
	}

	List<Step> profiles() {
		claude.refresh();
		boolean windows = AgentCliCheck.WINDOWS;
		return List.of(
				cliStep(claude, Tool.CLAUDE),
				command("Create a Work folder",
						"Keep Default for your usual account. In " + (windows ? "a fresh PowerShell window" : "Terminal")
						+ ", make a separate folder in your home directory for Work. Choose a new name if this folder is already in use.",
						windows ? "New-Item -ItemType Directory -Path \"$HOME\\.claude-work\"" : "mkdir -p \"$HOME/.claude-work\""),
				command("Sign in to the new profile",
						"CLAUDE_CONFIG_DIR tells Claude which folder to use. Run this in the same terminal, sign in with your Work account and check /status. "
						+ (windows ? "Close that PowerShell window afterward to clear the override."
								: "The override applies to this command only."),
						profileCommand(windows)),
				setting("Register the folder in Neu",
						"After the tutorial, open Edit → Settings → Claude Code and click Add config. Each profile needs a unique label. Neu passes the selected folder to Claude when the agent starts.",
						"ai.claude", "Claude Code • Add config"),
				new Step("Match the folder you used",
						"Use Work as the label. Browse to the .claude-work folder or paste its full path as shown in this example. Save. Repeat with a separate folder for another login. Keep credentials out of these fields.",
						() -> Target.local(settings, settings.tutorialProfileBounds(), "Example • Work profile"),
						() -> showSettings("ai.claude")),
				new Step("Choose Work before sending",
						"Select an Anthropic model. The profile picker appears beside it once you have a saved profile. Choose Work before your first message. The chat locks that choice. Use New chat to switch back to Default.",
						() -> picker(true), this::showAgent));
	}

	static String profileCommand(boolean windows) {
		return windows ? "$env:CLAUDE_CONFIG_DIR = \"$HOME\\.claude-work\"\nclaude"
				: "env CLAUDE_CONFIG_DIR=\"$HOME/.claude-work\" claude";
	}

	private Step projectStep() {
		ProjectPanelDisplay panel = neu.getProjectPanel();
		String intro = panel == null ? "This example appears where the panel opens. Choose Project → New Project or Open Project. "
				: panel.isPanelVisible() ? "Use the left panel to open files and run your project. "
				: "This button reveals the project panel. ";
		return new Step("Find your project files", intro
				+ "Graphs live in src, assets in res and libraries in lib. View → Toggle Project Panel shows or hides it.",
				() -> Target.display(panel == null ? example : panel, "Project panel"), () -> {
					workspace();
					if (panel == null) example = new ProjectExample(neu);
				});
	}

	private Step modelStep() {
		return new Step("Choose a model",
				"Use this picker to choose a provider and model. OpenAI uses Codex CLI, Anthropic uses Claude Code and Ollama can run a local model. You can build graphs without any of them.",
				() -> picker(false), this::showAgent);
	}

	private Target picker(boolean profile) {
		return Target.local(agent, agent.tutorialPickerBounds(profile), profile ? "Agent • Model and profile" : "Agent • Model");
	}

	private Step cliStep(AgentCliCheck check, Tool tool) {
		return new Step("Check " + tool.label, check::content, () -> picker(false), null, this::showAgent, check::refresh);
	}

	private Step pathsStep() {
		return setting("If Neu can’t find an installed CLI",
				"Go to Edit → Settings → Environment Variables → Quick add. Pick CLAUDE_CLI_PATH or CODEX_CLI_PATH, enter the full path to the executable and Save. Replay the check from Help → Tutorials.",
				"runtime.environment", "Environment Variables • Quick add");
	}

	private Step command(String title, String message, String command) {
		return new Step(title, () -> new Content(message, command), null, null, this::workspace, null);
	}

	private Step setting(String title, String message, String page, String label) {
		return setting(title, message, page, label, null);
	}

	private Step setting(String title, String message, String page, String label, String command) {
		return new Step(title, () -> new Content(message, command),
				() -> Target.local(settings, settings.tutorialControlBounds(), label), null,
				() -> showSettings(page), null);
	}

	private void showSettings(String page) {
		workspace();
		if (settings == null) {
			settings = SettingsDisplay.tutorialPreview(neu);
			settings.show();
		}
		settings.selectPage(page);
		settings.visible = true;
	}

	private void showAgent() {
		workspace(true);
	}

	private void workspace() {
		workspace(agentWasOpen);
	}

	private void workspace(boolean showAgent) {
		if (example != null) {
			example.destroy();
			example = null;
		}
		if (settings != null) settings.visible = false;
		if (agent.isPanelOpen() != showAgent) agent.togglePanel();
	}

	void close() {
		workspace();
		if (settings != null) settings.destroy();
		claude.close();
		codex.close();
	}

	/** On a clean install there is no ProjectSession. Illustrate the layout without creating files. */
	private static final class ProjectExample extends Display {
		private static final long serialVersionUID = 1L;

		ProjectExample(Neu neu) {
			super(neu, neu.getCamera(1), new Box());
			focusable = movable = hoverable = false;
			elevation = 5;
			think(0f);
		}

		@Override public void think(Float delta) {
			int top = graphicsPanel.getWorkspaceInsets().top;
			bounds.set(-graphicsPanel.getWidth() / 2f, top - graphicsPanel.getHeight() / 2f,
					ProjectPanelDisplay.DEFAULT_WIDTH, 240);
		}

		@Override public void draw(Graphics2D g) {
			int width = bounds.getWidth();
			g.setColor(NeuUI.PANEL);
			g.fillRect(0, 0, width, bounds.getHeight());
			g.setFont(NeuUI.titleFont());
			g.setColor(NeuUI.TEXT);
			g.drawString("Example project", 20, 29);
			NeuUI.divider(g, 0, 44, width);
			g.setFont(NeuUI.bodyFont());
			g.setColor(NeuUI.MUTED);
			g.drawString("Files", 20, 70);
			g.setColor(NeuUI.TEXT);
			g.drawString("▾  src", 20, 102);
			g.setColor(NeuUI.accent());
			g.drawString("main.neu", 50, 133);
			g.setColor(NeuUI.TEXT);
			g.drawString("▸  res", 20, 164);
			g.setColor(NeuUI.LIBRARY);
			g.drawString("▸  lib", 20, 195);
			NeuUI.divider(g, 0, 218, width);
		}

		@Override public void onFocus() {}
		@Override public void onMouseDown(Vector2D mouse, ButtonType button) {}
		@Override public void onMouseUp(Vector2D mouse, ButtonType button) {}
		@Override public void onScroll(Vector2D mouse, int amount) {}
	}
}
