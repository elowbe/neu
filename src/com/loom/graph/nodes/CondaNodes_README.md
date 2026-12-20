# Conda Nodes for Loom Runtime

This document describes the two new conda-related nodes: `CondaEnvCreateNode` and `CondaCommandExecuteNode`.

## CondaEnvCreateNode

Creates a new conda environment with specified packages and Python version.

### Input Attributes

- **environmentName** (String, required): Name of the conda environment to create
- **pythonVersion** (String, optional): Python version to install (default: "3.10")
- **packages** (JSONArray, optional): Array of package names to install (e.g., `["numpy", "pandas", "matplotlib"]`)
- **condaPath** (String, optional): Path to conda executable (auto-detected if not provided)
- **forceRecreate** (Boolean, optional): If true, removes existing environment before creating new one (default: false)

### Output Attributes

- **environmentPath** (String): Path to the created environment
- **creationLog** (String): Log output from conda create command
- **environmentExists** (Boolean): Whether the environment already existed before creation

### Example Usage

```json
{
  "environmentName": "my_ml_env",
  "pythonVersion": "3.9",
  "packages": ["numpy", "pandas", "scikit-learn", "matplotlib"],
  "forceRecreate": false
}
```

## CondaCommandExecuteNode

Executes commands within an activated conda environment.

### Input Attributes

- **environmentName** (String, required): Name of the conda environment to activate
- **command** (String, optional*): Shell command to execute in the environment
- **pythonScript** (String, optional*): Python code to execute directly
- **workingDirectory** (String, optional): Working directory for command execution
- **condaPath** (String, optional): Path to conda executable (auto-detected if not provided)
- **timeoutSeconds** (Integer, optional): Command timeout in seconds (default: 300)
- **activateOnly** (Boolean, optional): If true, only activate environment without running commands (default: false)
- **scriptArgs** (String, optional): Arguments to pass to Python script

*Note: Either `command`, `pythonScript`, or `activateOnly=true` must be provided.

### Output Attributes

- **output** (String): Standard output from the executed command
- **errorOutput** (String): Error output from the executed command
- **exitCode** (Integer): Exit code of the executed command
- **executionTimeMs** (Long): Time taken to execute the command in milliseconds
- **environmentPath** (String): Path to the activated environment

### Example Usage

#### Execute Python Script
```json
{
  "environmentName": "my_ml_env",
  "pythonScript": "import numpy as np; print('NumPy version:', np.__version__); print('Random array:', np.random.rand(3, 3))"
}
```

#### Run Shell Command
```json
{
  "environmentName": "my_ml_env",
  "command": "python -c \"import pandas as pd; df = pd.DataFrame({'A': [1, 2, 3]}); print(df)\""
}
```

#### Activate Environment Only
```json
{
  "environmentName": "my_ml_env",
  "activateOnly": true
}
```

## Platform Support

Both nodes support:
- **Windows**: Uses `cmd.exe` with conda activation
- **Linux/macOS**: Uses `bash` with conda initialization script

## Error Handling

Both nodes include comprehensive error handling:
- Environment existence validation
- Command timeout handling
- Proper error message propagation
- Automatic conda executable detection

## Integration Example

A typical workflow would be:

1. **CondaEnvCreateNode**: Create environment with required packages
2. **CondaCommandExecuteNode**: Execute Python scripts or commands in the environment

The nodes can be chained together, with the output of one feeding into the input of another.
