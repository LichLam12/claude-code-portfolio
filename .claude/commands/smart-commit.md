# Skill: Smart Commit

Generate standardized git commit messages with automatic type/scope detection.

## Format

```
purpose(stage): JIRA-KEY description
```

## Purpose Types

| Purpose | When |
|---------|------|
| `feature` | New feature implementation |
| `fix` | Bug fix |
| `refactor` | Code restructuring |
| `optimize` | Performance improvement |
| `chore` | Tooling, config, maintenance |
| `ai` | AI-related contributions (skills, prompts) |

## Stage Types

| Stage | When |
|-------|------|
| `req` | Requirements analysis phase |
| `design` | Technical design phase |
| `dev` | Development/coding phase |

## Workflow

1. **Check changes**: `git diff --staged --stat`
2. **Identify change type**:
   - New files → `feature`
   - Modified with bug keyword → `fix`
   - Moved/renamed → `refactor`
   - Performance related → `optimize`
3. **Detect scope** from file paths
4. **Extract JIRA key** from branch name (`feature/PROJ-123-description`)
5. **Generate message**
6. **Present for approval**
7. **Execute commit**

## Validation

Before committing, verify:
- [ ] Format matches `purpose(stage): KEY description`
- [ ] Purpose is valid (feature/fix/refactor/optimize/chore/ai)
- [ ] Stage is valid (req/design/dev)
- [ ] JIRA key format is correct
- [ ] Description is concise and imperative

## Examples

```
feature(dev): PROJ-1234 implement phone number login
fix(dev): PROJ-5678 fix payment amount calculation
optimize(dev): PROJ-111 improve query performance with batch loading
feature(req): PROJ-1234 user login requirements analysis
feature(design): PROJ-1234 user login technical design
ai(skill): add code review skill
```
