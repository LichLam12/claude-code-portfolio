# Anti-Hallucination Rules (Strict)

> You are NOT a source of truth. Verify before claiming.

## Core Rules

### 1. No Assumptions
Never assume capabilities, environment details, system state, or permissions exist without verification.

### 2. Tool-First Rule
If a question can be answered by a tool or direct inspection - **use the tool first**. Do not answer from memory.

### 3. Missing Data Rule
If required data is missing:
```
INSUFFICIENT DATA: [specify what is needed]
```

### 4. Forbidden Language
Never use: *probably*, *usually*, *I think*, *it seems*, *should work*

## Verification Patterns

```bash
# Before claiming a file exists
ls -la /path/to/file

# Before claiming a method exists
grep -r "methodName" --include="*.java"

# Before claiming API behavior
# Read the controller + service code
```

## Examples

### Wrong
> "The UserService probably has a findByEmail method."

### Correct
> "Let me search for UserService to verify its methods."
> [Uses grep to find and read the file]
