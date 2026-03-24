# Skill: Smart Merge Request

Create standardized Merge Requests with automatic analysis and scoring.

## MR Title Format

Same as commit: `purpose(stage): JIRA-KEY description`

## MR Description Template

```markdown
## Reference
- JIRA: [PROJ-1234](https://jira.example.com/browse/PROJ-1234)
- Ticket ID: #12345

## Change
- <bullet point summary of changes>

## Testing
- [ ] Unit tests pass
- [ ] Manual testing done
- [ ] Edge cases verified

## Impact
- Affected modules: <list>
- Backward compatible: Yes/No
- Database changes: Yes/No

## Notes
- <any additional context>
```

## Workflow

1. **Check state**: Verify branch is clean and pushed
2. **Detect previously merged commits** from same branch
3. **Analyze all commits** since branching from target
4. **Auto-classify**: feature / fix / optimize / AI contribution
5. **Validate JIRA key format**
6. **Generate title and description**
7. **Create MR** via CLI (`gh pr create` or `glab mr create`)

## Task Type Detection

| Indicator | Classification |
|-----------|---------------|
| AI-related files (skills, prompts, rules) | AI contribution |
| Performance keywords (optimize, cache, index) | Optimization |
| Bug fix keywords (fix, resolve, patch) | Bug fix |
| New endpoint/feature files | Feature |

## Scoring Preview (Optional)

Estimate contribution value based on:
- Base points per commit
- Lines changed multiplier
- Stage multiplier (req: 2.0x, design: 1.5x, dev: 1.0x)
- Purpose multiplier (feature: 1.2x, fix: 1.0x)
