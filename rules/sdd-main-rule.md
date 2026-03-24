# Spec-Driven Development (SDD)

Structured approach for complex features requiring formal specification and verification.

## When to Use
- New features spanning multiple modules
- API changes affecting external consumers
- Database schema changes
- Complex business logic

## Three Phases

### Phase 1: Specify
1. Gather requirements
2. Write user stories with acceptance criteria (Given/When/Then)
3. Define constraints
4. **Wait for approval**

### Phase 2: Design
1. Analyze existing architecture
2. Create design document with Mermaid diagrams
3. Define data model, API changes
4. Break into tasks with estimates
5. **Wait for approval**

### Phase 3: Verify
1. Run automated tests
2. Review code against design
3. Verify acceptance criteria met
4. **Wait for approval**

## Templates

### Specification
```markdown
# [SPEC] Feature Name

## Introduction
Brief description

## User Stories
### Story 1: [Title]
**As a** [role] **I want** [capability] **So that** [benefit]

**Acceptance Criteria:**
- Given [context], When [action], Then [outcome]

## Constraints
- Performance: [requirements]
- Security: [requirements]
```

### Design
```markdown
# [DESIGN] Feature Name

## Overview
## Architecture (Mermaid diagram)
## Data Model Changes
## API Changes
## Implementation Approach
## Task Breakdown
## Risk Assessment
```
