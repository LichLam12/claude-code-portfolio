# /review - Code Review

Delegate to `@quality-guardian` for systematic code review.

## Instructions

1. **Identify target files:**
   - If `$ARGUMENTS` provided, review that file
   - Otherwise, review staged changes: `git diff --staged --name-only`

2. **Review checklist:**

### Java Fundamentals
- [ ] Proper access modifiers
- [ ] Null safety (Optional, @NonNull)
- [ ] Specific exception handling
- [ ] No magic numbers/strings

### Spring Boot Patterns
- [ ] `@Transactional(readOnly = true)` for queries
- [ ] Constructor injection
- [ ] `@Valid` on request bodies
- [ ] No business logic in controllers

### Performance
- [ ] No N+1 queries
- [ ] Pagination for lists
- [ ] `FetchType.LAZY` for relationships

### Security
- [ ] Inputs validated
- [ ] No SQL injection
- [ ] Sensitive data not logged

## Arguments

- `$ARGUMENTS` - File path to review (optional)

## Output

```
## Code Review: <filename>

### Must Fix
- [ ] Line X: <critical issue>

### Should Fix
- [ ] Line Y: <improvement>

### Verdict: Approved / Changes Requested
```
