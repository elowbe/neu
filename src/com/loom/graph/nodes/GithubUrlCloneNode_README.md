# GitHub clone node

Install Git and make sure it is on your PATH. Use an HTTPS repository URL such as
`https://github.com/owner/project.git` or an SSH URL such as `git@github.com:owner/project.git`.
The default destination is the repository name under the working directory.
Set `targetDirectory` to choose a different path. Use a new directory, or set
`forceOverwrite` to allow an existing empty one. This node never deletes a directory.

Optional inputs include `branch`, a positive `depth`, `recursive` for submodules and
`timeoutSeconds` (default 600). Prefer a Git credential helper or SSH agent.
If you use the HTTPS `token` and `username` inputs, supply them at runtime. Literal
values may be saved in the graph. Git receives a temporary repository-specific
authorization header. The remote URL stays free of credentials.

Check `success` and `message` first. The node also returns `repositoryName`, `owner`,
`repositoryPath`, `isGitRepository`, `exitCode`, `executionTimeMs`, `cloneOutput`
and `errorOutput`. Each output stream is limited to one million characters.
