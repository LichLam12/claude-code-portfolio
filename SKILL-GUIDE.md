# Hướng dẫn chọn Skills theo Domain & Complexity

> Không phải project nào cũng cần full bộ 8 agents + 10 commands.
> Chọn đúng bộ skills phù hợp với project và team size.

---

## Tổng quan: 3 Tiers

```
┌─────────────────────────────────────────────────────┐
│  TIER 3: Enterprise (Full Orchestration)            │
│  8 agents, SDD workflow, MCP integrations           │
│  → Team 5+ người, microservices, critical systems   │
├─────────────────────────────────────────────────────┤
│  TIER 2: Team Project (Collaboration Focus)         │
│  4-5 agents, review + docs + commit standards       │
│  → Team 2-5 người, monolith/modular                 │
├─────────────────────────────────────────────────────┤
│  TIER 1: Solo / Simple (Essential Only)             │
│  2-3 commands, 1-2 rules                            │
│  → Side project, hackathon, learning                │
└─────────────────────────────────────────────────────┘
```

---

## TIER 1: Solo / Simple Project

**Dùng khi**: Side project, hackathon, pet project, học công nghệ mới

**Chỉ cần 3 thứ:**

| File | Mục đích |
|------|----------|
| `commands/commit.md` | Commit message chuẩn |
| `commands/review.md` | Self-review trước khi push |
| `CLAUDE.md` | Context project cho AI |

**Optional thêm:**
- `commands/diagram.md` - Vẽ diagram nhanh
- `rules/anti-hallucination.md` - Chống AI bịa

**Không cần**: Orchestrator, agents, SDD, MCP servers

```
~/.claude/
├── commands/
│   ├── commit.md        ← Commit chuẩn
│   └── review.md        ← Self-review
└── rules/
    └── anti-hallucination.md

<project>/
└── CLAUDE.md            ← Project context
```

---

## TIER 2: Team Project

**Dùng khi**: Team 2-5 người, có code review process, cần consistency

**Bộ core:**

| File | Mục đích |
|------|----------|
| `commands/commit.md` | Commit chuẩn team |
| `commands/review.md` | Code review checklist |
| `commands/mr-review.md` | MR review đa chiều |
| `commands/implement.md` | Implement có quy trình |
| `commands/docs.md` | Viết docs |
| `agents/feature-developer.md` | Coding standards |
| `agents/quality-guardian.md` | Review standards |
| `rules/api-design.md` | API conventions |
| `rules/error-handling.md` | Error patterns |

```
~/.claude/
├── agents/
│   ├── feature-developer.md
│   └── quality-guardian.md
├── commands/
│   ├── commit.md
│   ├── review.md
│   ├── mr-review.md
│   ├── implement.md
│   └── docs.md
└── rules/
    ├── api-design.md
    ├── error-handling.md
    └── anti-hallucination.md
```

---

## TIER 3: Enterprise

**Dùng khi**: Team lớn, microservices, critical business systems, cần traceability

**Full bộ** như portfolio hiện tại. Thêm MCP servers, orchestrator, SDD.

---

## Chia theo Domain

### Backend Java/Spring Boot (Banking / Finance)

```
agents/
├── feature-developer.md       ← Core: implement features
├── quality-guardian.md         ← Core: code review
└── code-simplifier.md         ← Optional: refactoring

commands/
├── commit.md
├── review.md
├── implement.md               ← 5-phase: DB → Service → API → Error → Test
└── mr-review.md

rules/
├── api-design.md              ← REST conventions, DTOs, validation
├── error-handling.md           ← Exception hierarchy, @ControllerAdvice
└── database-migrations.md     ← Flyway, safe DDL, indexing

domain-packs/fintech-core/rules/
├── money-handling.md          ← BigDecimal, rounding, currency
├── transaction-safety.md      ← Idempotency, double-entry, saga
├── compliance-security.md     ← PCI-DSS, AML, audit trail
└── event-sourcing.md          ← Event log, reconciliation

skills/
├── read-jira-ticket/          ← Parse ticket → breakdown + estimate
├── read-figma/                ← Design → API requirements
├── code-review/               ← Banking-specific review checklist
├── daily-standup/             ← Auto-gen standup từ git activity
├── bug-investigation/         ← Root cause analysis có cấu trúc
├── hotfix/                    ← Emergency P1 workflow
├── api-contract/              ← Generate OpenAPI spec
├── test-generation/           ← Unit + integration tests
├── smart-commit/              ← Conventional commits với JIRA key
└── smart-mr/                  ← Standardized MR descriptions
```

**Điểm nhấn**: Full dev lifecycle — từ đọc ticket → code → test → review → deploy → incident response

---

### Frontend React/Next.js

```
agents/
├── feature-developer.md       ← Adapt cho frontend
├── quality-guardian.md         ← Adapt checks cho React
└── code-simplifier.md

commands/
├── commit.md
├── review.md
└── implement.md

rules/
├── component-design.md        ← NEW: Component patterns
├── state-management.md        ← NEW: State patterns
└── anti-hallucination.md
```

**Rules khác biệt** (xem bên dưới trong domain-specific packs)

---

### Python / FastAPI / Django

```
agents/
├── feature-developer.md       ← Adapt cho Python
└── quality-guardian.md         ← Python-specific checks

commands/
├── commit.md
├── review.md
└── implement.md

rules/
├── api-design.md              ← Adapt cho FastAPI/Django REST
├── error-handling.md           ← Python exception patterns
└── database-migrations.md     ← Alembic/Django migrations
```

---

### DevOps / Infrastructure

```
agents/
├── solution-architect.md      ← Infra design
└── quality-guardian.md         ← Config review

commands/
├── commit.md
├── review.md
├── diagram.md                 ← Architecture diagrams
└── design.md                  ← Infra design docs

rules/
├── infrastructure.md          ← NEW: IaC patterns
├── security.md                ← NEW: Security standards
└── anti-hallucination.md
```

---

### Data Engineering

```
agents/
├── feature-developer.md       ← Pipeline development
└── solution-architect.md      ← Data architecture

commands/
├── commit.md
├── review.md
├── diagram.md                 ← Data flow diagrams
└── design.md

rules/
├── data-pipeline.md           ← NEW: ETL patterns
├── database-migrations.md     ← Schema management
└── anti-hallucination.md
```

---

## Bảng tổng hợp: Domain → Skills cần thiết

| Skill/Rule | Java BE | React FE | Python | DevOps | Data |
|------------|---------|----------|--------|--------|------|
| `/commit` | ✅ | ✅ | ✅ | ✅ | ✅ |
| `/review` | ✅ | ✅ | ✅ | ✅ | ✅ |
| `/implement` | ✅ | ✅ | ✅ | - | ✅ |
| `/mr-review` | ✅ | ✅ | ✅ | ✅ | - |
| `/design` | ✅ | - | ✅ | ✅ | ✅ |
| `/spec` | ✅ | - | ✅ | - | - |
| `/diagram` | ✅ | - | ✅ | ✅ | ✅ |
| `/five-whys` | ✅ | - | ✅ | ✅ | - |
| `/docs` | ✅ | ✅ | ✅ | - | - |
| `/plan` | ✅ | - | ✅ | - | - |
| `api-design` rule | ✅ | - | ✅ | - | - |
| `error-handling` rule | ✅ | ✅ | ✅ | - | - |
| `db-migrations` rule | ✅ | - | ✅ | - | ✅ |
| `anti-hallucination` | ✅ | ✅ | ✅ | ✅ | ✅ |
| `orchestrator` agent | ✅ | - | ✅ | - | - |
| `feature-developer` | ✅ | ✅ | ✅ | - | ✅ |
| `quality-guardian` | ✅ | ✅ | ✅ | ✅ | - |
| `code-simplifier` | ✅ | ✅ | ✅ | - | - |
| MCP (JIRA) | ✅ | ✅ | ✅ | ✅ | - |
| MCP (Memory) | ✅ | - | ✅ | - | - |

---

## Quick Start theo tình huống

### "Tôi mới bắt đầu side project"
```bash
# Chỉ cần copy 2 commands + 1 rule
cp commands/commit.md ~/.claude/commands/
cp commands/review.md ~/.claude/commands/
cp rules/anti-hallucination.md ~/.claude/rules/
# Tạo CLAUDE.md trong project
```

### "Tôi join team mới, muốn setup nhanh"
```bash
# Copy bộ team essentials
cp commands/{commit,review,mr-review,implement}.md ~/.claude/commands/
cp agents/{feature-developer,quality-guardian}.md ~/.claude/agents/
cp rules/{api-design,error-handling}.md ~/.claude/rules/
```

### "Tôi lead team, muốn full workflow"
```bash
# Copy everything
cp -r agents/ ~/.claude/agents/
cp -r commands/ ~/.claude/commands/
cp -r rules/ ~/.claude/rules/
```

### "Tôi đi phỏng vấn, muốn demo"
```bash
# Setup minimal nhưng impressive
cp commands/{commit,review,implement,diagram}.md ~/.claude/commands/
cp agents/{feature-developer,quality-guardian}.md ~/.claude/agents/
cp rules/{api-design,anti-hallucination}.md ~/.claude/rules/
# Demo: /implement + /review + /diagram
```
