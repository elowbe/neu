# Temporary Directory Node

## Overview
The `TemporaryDirectoryNode` creates a temporary directory that will automatically be deleted when the program exits. This is useful for storing temporary files during graph execution without worrying about cleanup.

## Features
- Creates a unique temporary directory with a UUID-based name
- Automatically cleans up on program exit via shutdown hooks
- Also cleans up when the graph is reset
- Optional custom prefix for directory naming

## Inputs
- **prefix** (String, optional): Custom prefix for the directory name. If not provided, defaults to "temp_"

## Outputs
- **directory** (File): The created temporary directory as a File object
- **path** (String): The absolute path to the temporary directory as a String
- **error** (String): Error message if directory creation fails, null otherwise

## Usage Example

### Basic Usage
1. Add a `TemporaryDirectoryNode` to your graph
2. Connect other nodes to use the `directory` or `path` output
3. The directory will be automatically deleted when:
   - The program exits
   - The graph is reset

### With Custom Prefix
1. Set the `prefix` input to something like "myapp_temp_"
2. The created directory will have a name like: `myapp_temp_<UUID>`

## Implementation Details

### Cleanup Strategy
The node uses a dual cleanup strategy:
1. **Graph Reset**: When `Graph.reset()` or `Graph.resetNoDestroy()` is called, all temporary directories are deleted
2. **JVM Shutdown Hook**: A shutdown hook ensures cleanup even if the program exits unexpectedly

### Directory Location
Temporary directories are created in the system's temp directory:
- **Windows**: Usually `C:\Users\<username>\AppData\Local\Temp\`
- **Linux/Mac**: Usually `/tmp/`

### Thread Safety
Each directory gets its own shutdown hook, ensuring proper cleanup even in multi-threaded scenarios.

## Example Workflow

```
TemporaryDirectoryNode
  └─> path output
       └─> StringAppendNode (append "/myfile.txt")
            └─> FileWriteNode
```

This workflow:
1. Creates a temporary directory
2. Constructs a file path within that directory
3. Writes a file to that location
4. Everything is cleaned up automatically on program exit

## Notes
- The directory is created empty - you must create files/subdirectories as needed
- All contents of the directory will be recursively deleted on cleanup
- If directory creation fails, check the `error` output for details



