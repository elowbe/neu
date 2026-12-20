package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class GithubUrlCloneNode extends BaseMacroNode {
    {
        nodeDescription = "Clones a GitHub repository into a local directory using Git, with optional branch, shallow depth, recursive submodules, credentials, and timeout. Use an unused destination or set forceOverwrite to accept an empty directory. Existing files are preserved.";
    }


    private static final int DEFAULT_TIMEOUT_SECONDS = 600; // 10 minutes default timeout for git clone
    private static final Pattern GITHUB_URL_PATTERN = Pattern.compile(
        "(?:https://github\\.com/|git@github\\.com:)([a-zA-Z0-9][a-zA-Z0-9-]*)/([a-zA-Z0-9_.-]+)"
    );

    public GithubUrlCloneNode(Graph graph) {
        super(graph);

        // Input attributes
        addAttribute(new Attribute(this, String.class, "githubUrl", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "targetDirectory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "branch", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "depth", IOState.INPUT, false)); // Shallow clone depth
        addAttribute(new Attribute(this, String.class, "username", IOState.INPUT, false)); // For authentication
        addAttribute(new Attribute(this, String.class, "token", IOState.INPUT, false)); // For authentication
        addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "recursive", IOState.INPUT, false)); // Clone submodules
        addAttribute(new Attribute(this, Boolean.class, "forceOverwrite", IOState.INPUT, false)); // Accept an existing empty directory

        // Output attributes
        addAttribute(new Attribute(this, String.class, "repositoryPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "repositoryName", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "owner", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "cloneOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "errorOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "exitCode", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "executionTimeMs", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isGitRepository", IOState.OUTPUT, false));

        // Set default values
        getAttribute("timeoutSeconds").setValue(DEFAULT_TIMEOUT_SECONDS);
        getAttribute("recursive").setValue(false);
        getAttribute("forceOverwrite").setValue(false);
    }

    @Override
    public void execute() {
        long startTime = System.currentTimeMillis();
        getAttribute("isGitRepository").setValue(false);
        for (String key : List.of("repositoryName", "repositoryPath", "owner", "cloneOutput", "errorOutput",
                "exitCode", "executionTimeMs")) {
            getAttribute(key).setValue(null);
        }

        String githubUrl = getAttributeValueAs("githubUrl", String.class);
        if (githubUrl == null || githubUrl.trim().isEmpty()) {
            setResult(false, "GitHub URL is required");
            return;
        }

        try {
            // Parse and validate GitHub URL
            GithubRepositoryInfo repoInfo = parseGithubUrl(githubUrl.trim());
            if (repoInfo == null) {
                setResult(false, "Expected an HTTPS or SSH GitHub repository URL");
                return;
            }

            // Set repository information outputs
            getAttribute("repositoryName").setValue(repoInfo.name);
            getAttribute("owner").setValue(repoInfo.owner);

            Path target = Path.of(determineTargetDirectory(repoInfo)).toAbsolutePath().normalize();
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                boolean allowEmpty = Boolean.TRUE.equals(getAttributeValueAs("forceOverwrite", Boolean.class));
                if (!allowEmpty || !Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                    setResult(false, "Choose an unused destination: " + target);
                    return;
                }
                try (var files = Files.list(target)) {
                    if (files.findAny().isPresent()) {
                        setResult(false, "Destination contains files, choose an empty directory: " + target);
                        return;
                    }
                }
            }
            Files.createDirectories(target.getParent());
            String targetDirectory = target.toString();
            CloneResult result = executeGitClone(repoInfo, targetDirectory);

            long executionTime = System.currentTimeMillis() - startTime;
            getAttribute("executionTimeMs").setValue(executionTime);
            getAttribute("cloneOutput").setValue(result.output);
            getAttribute("errorOutput").setValue(result.errorOutput);
            getAttribute("exitCode").setValue(result.exitCode);

            if (result.exitCode == 0) {
                // Verify it's a git repository
                boolean isGitRepo = new File(targetDirectory, ".git").exists();
                getAttribute("isGitRepository").setValue(isGitRepo);
                getAttribute("repositoryPath").setValue(targetDirectory);

                setResult(true, String.format("Repository '%s/%s' cloned successfully in %d ms to: %s",
                    repoInfo.owner, repoInfo.name, executionTime, targetDirectory));
            } else {
                setResult(false, String.format("Git clone failed with exit code %d\nError: %s\nOutput: %s",
                    result.exitCode, result.errorOutput, result.output));
            }

        } catch (Exception e) {
            long executionTime = System.currentTimeMillis() - startTime;
            getAttribute("executionTimeMs").setValue(executionTime);
            setResult(false, "Error cloning repository: " + e.getMessage());
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    private GithubRepositoryInfo parseGithubUrl(String url) {
        String clean = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        Matcher matcher = GITHUB_URL_PATTERN.matcher(clean);
        if (!matcher.matches()) return null;
        String name = matcher.group(2);
        if (name.endsWith(".git")) name = name.substring(0, name.length() - 4);
        if (name.isEmpty() || name.equals(".") || name.equals("..")) return null;
        return new GithubRepositoryInfo(matcher.group(1), name, clean);
    }

    private String determineTargetDirectory(GithubRepositoryInfo repoInfo) {
        String targetDirectory = getAttributeValueAs("targetDirectory", String.class);

        if (targetDirectory != null && !targetDirectory.trim().isEmpty()) {
            return targetDirectory.trim();
        }

        // Default to current directory + repository name
        return new File(System.getProperty("user.dir"), repoInfo.name).getAbsolutePath();
    }

    private CloneResult executeGitClone(GithubRepositoryInfo repo, String target)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "clone"));
        String branch = getAttributeValueAs("branch", String.class);
        if (branch != null && !branch.isBlank()) command.add("--branch=" + branch.strip());
        String depth = getAttributeValueAs("depth", String.class);
        if (depth != null && !depth.isBlank()) {
            int count = Integer.parseInt(depth.strip());
            if (count < 1) throw new IOException("Depth must be positive");
            command.add("--depth=" + count);
        }
        if (Boolean.TRUE.equals(getAttributeValueAs("recursive", Boolean.class))) command.add("--recursive");
        command.addAll(List.of("--", repo.originalUrl, target));

        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.put("GIT_TERMINAL_PROMPT", "0");
        String token = getAttributeValueAs("token", String.class);
        String username = getAttributeValueAs("username", String.class);
        if (repo.originalUrl.startsWith("https://") && token != null && !token.isBlank()) {
            String user = username == null || username.isBlank() ? "x-access-token" : username.strip();
            String auth = Base64.getEncoder().encodeToString((user + ":" + token.strip()).getBytes(StandardCharsets.UTF_8));
            // Only this repository gets the header. Keep credentials out of argv and the saved remote.
            int index = Integer.parseInt(env.getOrDefault("GIT_CONFIG_COUNT", "0"));
            env.put("GIT_CONFIG_COUNT", Integer.toString(index + 1));
            env.put("GIT_CONFIG_KEY_" + index, "http." + repo.originalUrl + ".extraHeader");
            env.put("GIT_CONFIG_VALUE_" + index, "Authorization: Basic " + auth);
        }

        Integer seconds = getAttributeValueAs("timeoutSeconds", Integer.class);
        int timeout = seconds == null || seconds <= 0 ? DEFAULT_TIMEOUT_SECONDS : seconds;
        Process process = builder.start();
        try {
            process.getOutputStream().close();
            StringBuilder stdout = new StringBuilder();
            StringBuilder stderr = new StringBuilder();
            Thread output = drain(process.inputReader(), stdout);
            Thread errors = drain(process.errorReader(), stderr);
            if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                return new CloneResult(-1, "", "Git clone timed out after " + timeout + " seconds");
            }
            output.join();
            errors.join();
            return new CloneResult(process.exitValue(), stdout.toString(), stderr.toString());
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }

    private static Thread drain(BufferedReader reader, StringBuilder text) {
        return Thread.startVirtualThread(() -> {
            try (reader) {
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    // Drain large progress streams even after the graph output limit.
                    int remaining = 1024 * 1024 - text.length();
                    if (remaining > 0) text.append(buffer, 0, Math.min(count, remaining));
                }
            } catch (IOException e) {
                text.append(e.getMessage());
            }
        });
    }

    private record GithubRepositoryInfo(String owner, String name, String originalUrl) {}
    private record CloneResult(int exitCode, String output, String errorOutput) {}
}
