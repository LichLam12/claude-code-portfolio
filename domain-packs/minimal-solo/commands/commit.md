# /commit - Prepare Commit Message

Delegate to `@git-assistant` to analyze staged changes and generate a conventional commit message.

## Instructions

1. Check staged changes: `git status` and `git diff --staged`
2. Review recent commits: `git log --oneline -5`
3. Determine commit type and scope
4. Generate commit message
5. **Wait for user approval before executing**

## Commit Types

| Emoji | Type | Description |
|-------|------|-------------|
| ✨ | feat | New features |
| 🐛 | fix | Bug fixes |
| 📝 | docs | Documentation |
| ♻️ | refactor | Code restructuring |
| ⚡️ | perf | Performance |
| ✅ | test | Tests |

## Format

```
<emoji> <type>(<scope>): <description>

[optional body]

Co-Authored-By: Claude <noreply@anthropic.com>
```

## Arguments

- `$ARGUMENTS` - Optional hint for commit focus
