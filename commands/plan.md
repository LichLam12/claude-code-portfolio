# /plan - Orchestrate Task

Analyze task and create multi-phase execution plan with subagent delegation.

## Instructions

1. Parse task from `$ARGUMENTS`
2. Assess complexity (simple vs complex)
3. For simple: execute directly
4. For complex: create Plan of Action

## Available Subagents

| Agent | When |
|-------|------|
| `@solution-architect` | Design, specifications |
| `@feature-developer` | Implementation |
| `@code-simplifier` | Post-implementation cleanup |
| `@quality-guardian` | Code review |
| `@documentation-specialist` | Documentation |
| `@git-assistant` | Commits |

## Arguments

- `$ARGUMENTS` - Task description

## Output

```
## Analysis
<Brief analysis>

## Plan of Action
Run ID: <TASK>-<YYYY-MM-DD>-<SEQ>

### Phase 1: <Name> → @<agent>
- Task: <description>
- Output: .agent-output/<run_id>/step-01.md

### Phase 2: ...

---
Awaiting approval to proceed (1/2/3)
```

## Rules

- **Always wait for approval**
- **Sequential execution**
- **One run_id per plan**
