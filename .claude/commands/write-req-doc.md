# Skill: Write Requirements Document

Generate requirements analysis documents with structured acceptance criteria.

## When to Use

- Required for tasks >= 2 hours estimated effort
- Ensures clear understanding before design/implementation

## File Location

```
docs/requirements/PROJ-{ID}-{requirement-name}.md
```

## Document Template

```markdown
# Requirements: [Feature Name]

## 1. Overview
What problem does this solve? Who benefits?

## 2. Scope

### In Scope
- [ ] Feature A
- [ ] Feature B

### Out of Scope
- Feature X (deferred to next sprint)

## 3. Business Flow

```mermaid
flowchart TD
    A[User Action] --> B{Validation}
    B -->|Valid| C[Process]
    B -->|Invalid| D[Error Message]
    C --> E[Success Response]
```

## 4. Acceptance Criteria

### Story 1: [Title]
**As a** [role]
**I want** [capability]
**So that** [benefit]

**Criteria:**
- Given [context], When [action], Then [outcome]
- Given [context], When [action], Then [outcome]

### Story 2: [Title]
...

## 5. Dependencies & Constraints

### Dependencies
- External service: [name]
- Database: [tables]

### Constraints
- Performance: Response < 200ms
- Security: Auth required

## 6. Questions & Risks

### Open Questions
- [ ] Question 1?
- [ ] Question 2?

### Risks
| Risk | Impact | Mitigation |
|------|--------|------------|
| Risk 1 | High | Plan |
```

## Workflow

1. Understand the requirement from user input
2. Research codebase for existing patterns
3. Generate requirements document
4. Present for review
5. Save to `docs/requirements/` after approval
