package com.loom.graph.nodes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import com.loom.Constants;
import com.loom.comfyui.ComfyuiDesktopUtil;
import com.loom.comfyui.ComfyuiDesktopUtil.CommandResult;
import com.loom.comfyui.ComfyuiDesktopUtil.InstallInfo;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class ComfyuiCustomNodeInstallNode extends BaseMacroNode {
    {
        nodeDescription = "Clones a GitHub custom-node repository into ComfyUI's custom_nodes directory and installs its requirements with the resolved Python executable. Reports resolved paths, process output/exit codes, and whether installation already existed.";
    }

	private static final long DEFAULT_TIMEOUT_SECONDS = 60L * 30L;

	public ComfyuiCustomNodeInstallNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_COMFYUI;
		async = true;

		addAttribute(new Attribute(this, String.class, "githubUrl", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "installDirectory", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "customNodesDirectory", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "pythonExecutable", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "requirementsFilename", IOState.INPUT, false));
		addAttribute(new Attribute(this, Long.class, "timeoutSeconds", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "repositoryDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "resolvedInstallDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "resolvedCustomNodesDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "resolvedPythonExecutable", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "requirementsPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "gitOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "pipOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "gitExitCode", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "pipExitCode", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "alreadyInstalled", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "requirementsInstalled", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));

		getAttribute("requirementsFilename").setValue("requirements.txt");
		getAttribute("timeoutSeconds").setValue(DEFAULT_TIMEOUT_SECONDS);
	}

	@Override
	public void execute() {
		try {
			String githubUrl = getAttributeValueAs("githubUrl", String.class);
			String repositoryName = ComfyuiDesktopUtil.parseRepositoryName(githubUrl);
			if (repositoryName == null || repositoryName.isBlank()) {
				setAttribute("status", "Invalid GitHub URL.");
				setResult(false, "Invalid GitHub URL: " + githubUrl);
				return;
			}

			ResolvedPaths resolvedPaths = resolvePaths();
			if (resolvedPaths.customNodesDirectory == null) {
				setAttribute("status", "Could not resolve ComfyUI custom_nodes directory.");
				setResult(false,
						"Could not resolve the ComfyUI custom_nodes directory. Install ComfyUI Desktop first or provide customNodesDirectory.");
				return;
			}

			File customNodesDirectory = resolvedPaths.customNodesDirectory.getAbsoluteFile();
			if (customNodesDirectory.exists() == false && customNodesDirectory.mkdirs() == false) {
				setAttribute("status", "Failed to create custom_nodes directory.");
				setResult(false, "Failed to create custom_nodes directory: " + customNodesDirectory.getAbsolutePath());
				return;
			}

			File repositoryDirectory = new File(customNodesDirectory, repositoryName).getAbsoluteFile();
			setAttribute("repositoryDirectory", repositoryDirectory.getAbsolutePath());
			setAttribute("resolvedCustomNodesDirectory", customNodesDirectory.getAbsolutePath());
			setAttribute("resolvedInstallDirectory",
					resolvedPaths.installDirectory != null ? resolvedPaths.installDirectory.getAbsolutePath() : "");
			setAttribute("resolvedPythonExecutable",
					resolvedPaths.pythonExecutable != null ? resolvedPaths.pythonExecutable.getAbsolutePath() : "");

			boolean alreadyInstalled = repositoryDirectory.exists();
			setAttribute("alreadyInstalled", alreadyInstalled);

			if (alreadyInstalled) {
				File gitDirectory = new File(repositoryDirectory, ".git");
				if (gitDirectory.exists() == false) {
					setAttribute("status", "Target directory already exists and is not a git repository.");
					setResult(false, "Target directory already exists and is not a git repository: "
							+ repositoryDirectory.getAbsolutePath());
					return;
				}
				setAttribute("gitOutput", "Repository already exists. Skipping clone.");
				setAttribute("gitExitCode", 0);
			} else {
				setAttribute("status", "Cloning custom node repository...");
				CommandResult gitResult = ComfyuiDesktopUtil.executeCommand(
						List.of("git", "clone", githubUrl, repositoryDirectory.getAbsolutePath()),
						customNodesDirectory, getTimeoutSeconds(), true, null, null);
				setAttribute("gitOutput", gitResult.stdout);
				setAttribute("gitExitCode", gitResult.exitCode);
				if (gitResult.timedOut) {
					setAttribute("status", "git clone timed out.");
					setResult(false, "git clone timed out for " + githubUrl);
					return;
				}
				if (gitResult.exitCode != 0) {
					setAttribute("status", "git clone failed.");
					setResult(false, "git clone failed for " + githubUrl + " with exit code " + gitResult.exitCode);
					return;
				}
			}

			File requirementsFile = new File(repositoryDirectory,
					getAttributeValueAs("requirementsFilename", String.class)).getAbsoluteFile();
			setAttribute("requirementsPath", requirementsFile.getAbsolutePath());

			if (requirementsFile.exists() == false || requirementsFile.isFile() == false) {
				setAttribute("requirementsInstalled", false);
				setAttribute("pipExitCode", 0);
				setAttribute("pipOutput", "No requirements file found. Clone completed.");
				setAttribute("status", "Custom node installed. No requirements file found.");
				setResult(true, buildSuccessMessage(repositoryDirectory, resolvedPaths.installDirectory, false));
				return;
			}

			if (resolvedPaths.pythonExecutable == null) {
				setAttribute("status", "Could not locate the ComfyUI Desktop python executable.");
				setResult(false,
						"Could not locate the ComfyUI Desktop python executable. Provide pythonExecutable or install ComfyUI Desktop first.");
				return;
			}

			setAttribute("status", "Installing custom node requirements...");
			List<String> pipCommand = new ArrayList<>();
			pipCommand.add(resolvedPaths.pythonExecutable.getAbsolutePath());
			pipCommand.add("-m");
			pipCommand.add("pip");
			pipCommand.add("install");
			pipCommand.add("-r");
			pipCommand.add(requirementsFile.getAbsolutePath());

			CommandResult pipResult = ComfyuiDesktopUtil.executeCommand(pipCommand, repositoryDirectory,
					getTimeoutSeconds(), true, null, null);
			setAttribute("pipOutput", pipResult.stdout);
			setAttribute("pipExitCode", pipResult.exitCode);
			setAttribute("requirementsInstalled", pipResult.exitCode == 0 && pipResult.timedOut == false);

			if (pipResult.timedOut) {
				setAttribute("status", "pip install timed out.");
				setResult(false, "pip install timed out for " + requirementsFile.getAbsolutePath());
				return;
			}

			if (pipResult.exitCode != 0) {
				setAttribute("status", "pip install failed.");
				setResult(false, "pip install failed for " + requirementsFile.getAbsolutePath() + " with exit code "
						+ pipResult.exitCode);
				return;
			}

			setAttribute("status", "Custom node installed successfully.");
			setResult(true, buildSuccessMessage(repositoryDirectory, resolvedPaths.installDirectory, true));
		} catch (Exception e) {
			setAttribute("status", "Failed to install custom node.");
			setResult(false, "Failed to install custom node: " + e.getMessage());
			e.printStackTrace();
		}
	}

	private ResolvedPaths resolvePaths() {
		ResolvedPaths resolvedPaths = new ResolvedPaths();

		File installDirectoryInput = toFile(getAttributeValueAs("installDirectory", String.class));
		File customNodesDirectoryInput = toFile(getAttributeValueAs("customNodesDirectory", String.class));
		File pythonExecutableInput = toFile(getAttributeValueAs("pythonExecutable", String.class));

		if (installDirectoryInput != null) {
			resolvedPaths.installDirectory = ComfyuiDesktopUtil.normalizeInstallDirectory(installDirectoryInput);
		}

		if (resolvedPaths.installDirectory == null && customNodesDirectoryInput != null) {
			File normalized = ComfyuiDesktopUtil.normalizeInstallDirectory(customNodesDirectoryInput);
			if (normalized != null) {
				resolvedPaths.installDirectory = normalized;
			}
		}

		if (resolvedPaths.installDirectory == null) {
			InstallInfo detectedInstall = ComfyuiDesktopUtil.detectInstall(installDirectoryInput);
			if (detectedInstall != null) {
				resolvedPaths.installDirectory = detectedInstall.installDirectory;
				resolvedPaths.customNodesDirectory = detectedInstall.customNodesDirectory;
				resolvedPaths.pythonExecutable = detectedInstall.pythonExecutable;
			}
		}

		if (resolvedPaths.customNodesDirectory == null) {
			if (customNodesDirectoryInput != null) {
				if ("custom_nodes".equalsIgnoreCase(customNodesDirectoryInput.getName())) {
					resolvedPaths.customNodesDirectory = customNodesDirectoryInput.getAbsoluteFile();
				} else {
					resolvedPaths.customNodesDirectory = new File(customNodesDirectoryInput, "custom_nodes").getAbsoluteFile();
				}
			} else if (resolvedPaths.installDirectory != null) {
				resolvedPaths.customNodesDirectory = new File(resolvedPaths.installDirectory, "custom_nodes").getAbsoluteFile();
			}
		}

		if (resolvedPaths.pythonExecutable == null) {
			if (pythonExecutableInput != null && pythonExecutableInput.exists()) {
				resolvedPaths.pythonExecutable = pythonExecutableInput.getAbsoluteFile();
			} else if (resolvedPaths.installDirectory != null) {
				resolvedPaths.pythonExecutable = ComfyuiDesktopUtil.resolvePythonExecutable(resolvedPaths.installDirectory);
			}
		}

		return resolvedPaths;
	}

	private String buildSuccessMessage(File repositoryDirectory, File installDirectory, boolean installedRequirements) {
		List<String> lines = new ArrayList<>();
		lines.add("Custom node installed: " + repositoryDirectory.getAbsolutePath());
		if (installDirectory != null) {
			lines.add("ComfyUI install: " + installDirectory.getAbsolutePath());
		}
		lines.add(installedRequirements ? "requirements.txt installed successfully."
				: "No requirements.txt was found, so dependency install was skipped.");
		return String.join("\n", lines);
	}

	private long getTimeoutSeconds() {
		Long timeoutSeconds = getAttributeValueAs("timeoutSeconds", Long.class);
		return timeoutSeconds != null && timeoutSeconds > 0 ? timeoutSeconds : DEFAULT_TIMEOUT_SECONDS;
	}

	private File toFile(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return new File(value.trim());
	}

	private static final class ResolvedPaths {
		private File installDirectory;
		private File customNodesDirectory;
		private File pythonExecutable;
	}
}
