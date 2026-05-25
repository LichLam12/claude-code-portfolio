# Skill: Capture Knowledge

Auto-capture design decisions, architecture insights, and debugging findings from conversation context.

## Purpose

Persist valuable knowledge discovered during conversations so it's available in future sessions. Works with a memory system (MCP server) for cross-session retrieval.

## What to Capture

| Type | Example |
|------|---------|
| Design decisions | "We chose event sourcing over CRUD because..." |
| Architecture patterns | "Service A communicates with B via Kafka topic X" |
| Root cause findings | "The timeout was caused by missing index on column Y" |
| Trade-offs | "We sacrificed X for Y because..." |
| Anti-patterns found | "Don't use approach X because it causes Y" |

## What NOT to Capture

- Commits and MR details (auto-captured by hooks)
- Design/req docs (captured by write-design/write-req skills)
- Trivial or obvious information
- Temporary debugging state

## Workflow

1. **Analyze conversation** for insight-worthy content
2. **Auto-draft** a structured observation:
   - Title (~50 chars)
   - Summary (max 150 chars)
   - Full content (structured markdown)
3. **Present draft** for confirmation
4. **Store** via MCP server or local file
5. **Confirm** with search tips

## Observation Format

```markdown
### Title
<concise title>

### Summary
<one-line summary for search results>

### Content
**Decision/Finding:** <what was decided/discovered>

**Context:** <why this came up>

**Reasoning:** <why this approach was chosen>

**Trade-offs:**
- Pro: <benefit>
- Con: <cost>

**Alternatives Considered:**
- Option A: <rejected because...>

**Related Files:**
- path/to/file.java
```

## Examples

### After design discussion
> **Title:** Order sync uses dual-write pattern
> **Summary:** Finance writes first, Order shadow-writes via Feign
> **Content:** Decision to use dual-write with Finance as master...

### After debugging session
> **Title:** Payment timeout caused by missing index
> **Summary:** payment_transactions table missing index on status+created_at
> **Content:** Root cause: Full table scan on 2M rows...
