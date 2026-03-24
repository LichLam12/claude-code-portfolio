# /mr-review - Merge Request Review

Delegate to `@quality-guardian` for comprehensive MR review.

## Instructions

1. Parse arguments: `<source-branch> [target-branch]`
2. Fetch and diff branches:
   ```bash
   git diff --name-status origin/<target>..origin/<source>
   git log --oneline origin/<target>..origin/<source>
   ```
3. Run anti-pattern detection
4. Review from 6 perspectives: Product, Code Quality, Testing, Security, DevOps, API Design

## Arguments

- `$ARGUMENTS` - Format: `<source-branch> [target-branch=master]`

## Output

```
## MR Review: <source> → <target>

**Files:** X | **Commits:** Y

### Review by Perspective
#### Code Quality - ✅/⚠️ findings
#### Security - ✅/⚠️ findings
#### Testing - ✅/⚠️ findings

### Must Fix
### Should Fix
### Positive

**Verdict:** Approved / Changes Requested
```
