# Skill: Write Design Document

Generate technical design documents following enterprise standards.

## When to Use

- Required for tasks >= 2 hours estimated effort
- Can skip for < 2 hours or urgent hotfixes

## File Location

```
docs/design/PROJ-{ID}-{requirement-name}-design.md
```

## Document Template

```markdown
# Technical Design: [Feature Name]

## 1. Overview
Brief description: what, why, and for whom.

## 2. Architecture
```mermaid
sequenceDiagram
    participant Client
    participant API as Controller
    participant SVC as Service
    participant DB as Database

    Client->>API: Request
    API->>SVC: Process
    SVC->>DB: Query
    DB-->>SVC: Result
    SVC-->>API: Response
    API-->>Client: Result
```

## 3. API Design

| Method | Path | Description |
|--------|------|-------------|
| POST | /api/v2/resource | Create resource |
| GET | /api/v2/resource/{id} | Get by ID |

### Request/Response
```json
// Request
{ "field": "value" }

// Response
{ "id": 123, "status": "SUCCESS" }
```

## 4. Data Model

### New Tables
```sql
CREATE TABLE new_table (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ...
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

### Entity Mapping
```java
@Entity
@Table(name = "new_table")
public class NewEntity { ... }
```

## 5. Core Flows
Describe main business logic flows with Mermaid diagrams.

## 6. Impact Scope
- Affected modules
- Downstream dependencies
- Performance considerations

## 7. Effort Estimation

| # | Task | Size | Module |
|---|------|------|--------|
| 1 | Create migration | S | database |
| 2 | Implement service | M | service |
| 3 | Create API endpoint | S | api |

## 8. Risks & Mitigation

| Risk | Probability | Impact | Mitigation |
|------|-------------|--------|------------|
| Risk 1 | Med | High | Plan |
```

## Workflow

1. Check if requirements doc exists
2. Read and analyze relevant codebase
3. Generate design document
4. Include Mermaid diagrams for architecture
5. Present for review
6. Save to `docs/design/` after approval
