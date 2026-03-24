# Claude Code AI-Assisted Development Portfolio

> A complete AI-assisted software development workflow built on Claude Code CLI.
> Includes custom agents, skills, rules, and commands for enterprise Java/Spring Boot development.

## What is this?

This is a **ready-to-use Claude Code configuration** demonstrating how to build a structured AI development workflow with:

- **8 Specialized Agents** - Each with distinct expertise (architect, developer, reviewer, etc.)
- **10 Slash Commands** - Quick actions for common tasks (`/implement`, `/review`, `/commit`...)
- **6 Custom Skills** - Reusable capabilities (smart commits, MR creation, design docs...)
- **6 Rules** - Coding standards enforced by AI (API design, error handling, migrations...)
- **Orchestrator Pattern** - Task decomposition and delegation across agents

## Architecture Overview

```
┌─────────────────────────────────────────┐
│            USER REQUEST                  │
└──────────────┬──────────────────────────┘
               │
        ┌──────▼──────┐
        │ ORCHESTRATOR │  ← Analyzes, plans, delegates
        └──────┬──────┘
               │
    ┌──────────┼──────────┬──────────┐
    │          │          │          │
┌───▼───┐ ┌───▼───┐ ┌───▼───┐ ┌───▼───┐
│Arch.  │ │Dev    │ │Review │ │Docs   │
│Design │ │Code   │ │QA     │ │Write  │
└───┬───┘ └───┬───┘ └───┬───┘ └───────┘
    │         │         │
    │    ┌────▼────┐    │
    │    │Simplify │    │
    │    │Refactor │    │
    │    └────┬────┘    │
    │         │         │
    └─────────┼─────────┘
              │
       ┌──────▼──────┐
       │ GIT COMMIT  │
       └─────────────┘
```

## Project Structure

```
claude-code-portfolio/
├── README.md                          # This file
├── CLAUDE-CODE-KNOWLEDGE.md           # Comprehensive guide (Vietnamese)
│
├── agents/                            # Subagent definitions
│   ├── orchestrator.md                # Task coordination
│   ├── solution-architect.md          # System design & specs
│   ├── feature-developer.md           # Java/Spring Boot implementation
│   ├── code-simplifier.md             # DRY/Clean Code refactoring
│   ├── quality-guardian.md            # Code review (6 perspectives)
│   ├── git-assistant.md               # Conventional commits
│   ├── documentation-specialist.md    # Javadoc, OpenAPI, docs
│   └── memory-curator.md             # Knowledge base maintenance
│
├── commands/                          # Slash commands
│   ├── commit.md                      # /commit - Conventional commits
│   ├── review.md                      # /review - Code review
│   ├── implement.md                   # /implement - 5-phase feature dev
│   ├── design.md                      # /design - Technical design doc
│   ├── spec.md                        # /spec - Formal specification
│   ├── mr-review.md                   # /mr-review - MR review
│   ├── diagram.md                     # /diagram - Mermaid diagrams
│   ├── five-whys.md                   # /five-whys - Root cause analysis
│   ├── docs.md                        # /docs - Generate documentation
│   └── plan.md                        # /plan - Task orchestration
│
├── rules/                             # AI behavior rules
│   ├── api-design.md                  # REST API standards
│   ├── error-handling.md              # Exception handling patterns
│   ├── database-migrations.md         # MySQL/Flyway best practices
│   ├── orchestrator.md                # Delegation rules
│   ├── sdd-main-rule.md              # Spec-Driven Development
│   └── anti-hallucination.md         # Prevent AI speculation
│
├── skills/                            # Custom skills
│   ├── smart-commit/SKILL.md         # Standardized commit format
│   ├── smart-mr/SKILL.md             # Automated MR creation
│   ├── write-design-doc/SKILL.md     # Design doc generation
│   ├── write-req-doc/SKILL.md        # Requirements doc generation
│   ├── capture-knowledge/SKILL.md    # Knowledge persistence
│   └── ticket-analysis/SKILL.md      # Customer ticket investigation
│
└── examples/                          # Configuration examples
    ├── settings.json                  # Global settings
    ├── settings.local.json            # Project permissions
    ├── mcp.json                       # MCP server config
    └── CLAUDE.md                      # Project memory example
```

## How to Install

### 1. Copy agents, commands, rules to your Claude config

```bash
# Copy to global config
cp -r agents/ ~/.claude/agents/
cp -r commands/ ~/.claude/commands/
cp -r rules/ ~/.claude/rules/
```

### 2. Configure settings

```bash
# Global settings
cp examples/settings.json ~/.claude/settings.json

# Project-specific
cp examples/settings.local.json <your-project>/.claude/settings.local.json
cp examples/mcp.json <your-project>/.mcp.json
cp examples/CLAUDE.md <your-project>/CLAUDE.md
```

### 3. Start using

```bash
cd your-project
claude

# Try these commands:
/plan implement user authentication
/implement REST API for orders
/review src/OrderService.java
/commit
/diagram sequence order creation flow
```

## Key Concepts

### Agents vs Commands vs Skills

| Concept | What | Where | How to use |
|---------|------|-------|------------|
| **Agent** | AI persona with specific expertise | `~/.claude/agents/` | Delegated by orchestrator |
| **Command** | Slash command shortcut | `~/.claude/commands/` | Type `/command-name` |
| **Skill** | Reusable capability (plugin) | `~/.claude/plugins/*/skills/` | Via command wrapper |
| **Rule** | Behavioral constraint | `~/.claude/rules/` | Always active |

### Orchestrator Pattern

The orchestrator analyzes requests and delegates to specialized agents:

```
/plan implement payment retry with exponential backoff

→ Analysis: Complex task requiring design + implementation + review
→ Plan:
  Phase 1: @solution-architect → Design retry mechanism
  Phase 2: @feature-developer → Implement
  Phase 3: @code-simplifier → Refactor
  Phase 4: @quality-guardian → Review
  Phase 5: @git-assistant → Commit
```

### Spec-Driven Development (SDD)

Three-phase approach for complex features:

```
SPECIFY → DESIGN → VERIFY
   ↓         ↓        ↓
 User      Arch     Code
Stories  Diagrams  Review
 A.C.    API/DB    Tests
```

Each phase requires **explicit approval** before proceeding.

## Demo Scenarios

### Scenario 1: Feature Implementation
```bash
/spec subscription pause feature     # Phase 1: Specify
/design subscription pause feature   # Phase 2: Design
/implement subscription pause        # Phase 3: Implement
/review                              # Phase 4: Review
/commit                              # Phase 5: Commit
```

### Scenario 2: Bug Investigation
```bash
/five-whys Payment silently fails for ACH customers
```

### Scenario 3: MR Review
```bash
/mr-review feature/payment-retry master
```

### Scenario 4: Architecture Visualization
```bash
/diagram sequence payment processing flow
/diagram er order database tables
/diagram component system architecture
```

## Tech Stack Compatibility

This configuration is optimized for:
- **Java 17+** / **Spring Boot 3.x**
- **MySQL** / **PostgreSQL**
- **Maven** / **Gradle**
- **GitLab** / **GitHub**
- **JIRA** / **Linear** (via MCP)

But the patterns (agents, commands, rules) work with **any language/framework** - just adapt the rules content.

---

## Tài liệu tiếng Việt

Xem file [CLAUDE-CODE-KNOWLEDGE.md](./CLAUDE-CODE-KNOWLEDGE.md) cho hướng dẫn chi tiết bằng tiếng Việt, bao gồm:
- Kiến thức tổng hợp về Claude Code
- Cách tạo agents, skills, rules, commands
- Tips phỏng vấn
- Workflow thực tế

---

Built with Claude Code CLI | Anthropic
