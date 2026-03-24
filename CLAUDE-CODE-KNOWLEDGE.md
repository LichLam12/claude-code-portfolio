# Claude Code - Kiến Thức Tổng Hợp

> Tài liệu này tổng hợp toàn bộ kiến thức về Claude Code CLI - từ cơ bản đến nâng cao.
> Dùng để ôn tập và trình bày trong phỏng vấn.

---

## Mục Lục

1. [Claude Code là gì?](#1-claude-code-là-gì)
2. [Cài đặt & Setup](#2-cài-đặt--setup)
3. [Cấu trúc thư mục `.claude/`](#3-cấu-trúc-thư-mục-claude)
4. [Rules - Quy tắc cho AI](#4-rules---quy-tắc-cho-ai)
5. [Agents - Subagent chuyên biệt](#5-agents---subagent-chuyên-biệt)
6. [Commands - Slash commands tự tạo](#6-commands---slash-commands-tự-tạo)
7. [Skills - Plugin skills](#7-skills---plugin-skills)
8. [MCP Servers - Kết nối tool bên ngoài](#8-mcp-servers---kết-nối-tool-bên-ngoài)
9. [Settings & Permissions](#9-settings--permissions)
10. [CLAUDE.md - Project Memory](#10-claudemd---project-memory)
11. [Workflow thực tế](#11-workflow-thực-tế)
12. [Tips phỏng vấn](#12-tips-phỏng-vấn)

---

## 1. Claude Code là gì?

Claude Code là **CLI tool chính thức** của Anthropic, cho phép dùng Claude AI trực tiếp trong terminal/IDE để:

- Đọc, viết, sửa code
- Chạy lệnh terminal
- Tìm kiếm codebase
- Review code, tạo commit, MR
- Tự động hóa workflow phát triển phần mềm

**Khác biệt so với ChatGPT/Cursor:**
- Claude Code chạy trong **terminal**, không phải browser
- Có thể **tùy biến sâu**: tạo agents, skills, rules riêng
- Hỗ trợ **MCP protocol** để kết nối với tool bên ngoài (JIRA, DB, browser...)
- Có hệ thống **subagent** - delegate task cho các agent chuyên biệt

---

## 2. Cài đặt & Setup

### Cài đặt cơ bản

```bash
# Cài Claude Code
npm install -g @anthropic-ai/claude-code

# Hoặc dùng brew
brew install claude-code

# Chạy trong project
cd /path/to/project
claude
```

### Cấu hình API key

```bash
# Set API key (hoặc đăng nhập qua browser)
export ANTHROPIC_API_KEY=sk-ant-xxx
```

### Khởi tạo trong project

```bash
cd my-project
claude  # Lần đầu sẽ tạo .claude/ directory
```

---

## 3. Cấu trúc thư mục `.claude/`

Đây là **core** của việc customize Claude Code:

```
~/.claude/                          # GLOBAL config (áp dụng mọi project)
├── settings.json                   # Model, global settings
├── rules/                          # Rules (quy tắc hành vi)
│   ├── orchestrator.md
│   ├── api-design.md
│   ├── error-handling.md
│   └── ...
├── agents/                         # Subagent definitions
│   ├── feature-developer.md
│   ├── quality-guardian.md
│   ├── solution-architect.md
│   └── ...
├── commands/                       # Slash commands (/commit, /review, ...)
│   ├── commit.md
│   ├── review.md
│   ├── implement.md
│   └── ...
└── plugins/                        # Plugins & Skills
    └── lofty-claude-skills/
        ├── skills/
        ├── commands/
        └── worker/                 # MCP server code

<project>/.claude/                  # PROJECT-SPECIFIC config
├── settings.local.json             # Permissions cho project này
└── ...

<project>/.mcp.json                 # MCP server config cho project
<project>/CLAUDE.md                 # Project context & memory
```

### Giải thích đơn giản

| Thư mục | Vai trò | Ví dụ |
|---------|---------|-------|
| `rules/` | "Luật chơi" cho AI | "Phải dùng constructor injection" |
| `agents/` | "Nhân viên chuyên môn" | Feature Developer, Code Reviewer |
| `commands/` | "Nút bấm nhanh" | `/commit`, `/review`, `/implement` |
| `plugins/skills/` | "Kỹ năng đặc biệt" | Tạo MR theo chuẩn công ty |
| `CLAUDE.md` | "Sổ tay dự án" | Kiến trúc, quy ước, context |

---

## 4. Rules - Quy tắc cho AI

### Rules là gì?

Rules là các file `.md` trong `~/.claude/rules/` chứa **quy tắc bắt buộc** mà Claude phải tuân theo. Giống như "nội quy công ty" cho AI.

### Cách tạo Rule

Tạo file `.md` trong `~/.claude/rules/`:

```markdown
# Rule: API Design Standards

## Khi nào áp dụng
- Khi tạo/sửa REST API endpoints
- Khi review code có API changes

## Quy tắc
1. URL phải dùng plural nouns: `/orders` không phải `/order`
2. Dùng lowercase-with-hyphens: `/order-items`
3. Luôn dùng DTO, không expose entity
4. Luôn có `@Valid` trên request body

## Ví dụ đúng
```java
@PostMapping("/api/v2/orders")
public ResponseEntity<OrderResponse> create(
    @Valid @RequestBody OrderCreateRequest request) {
    // ...
}
```

## Ví dụ sai
```java
// SAI: expose entity, không validation
@PostMapping("/order")
public Order create(@RequestBody Order order) { ... }
```
```

### Các loại Rule phổ biến

| Rule | Mục đích |
|------|----------|
| `api-design.md` | Chuẩn REST API |
| `error-handling.md` | Xử lý exception thống nhất |
| `database-migrations.md` | An toàn khi thay đổi DB |
| `anti-hallucination.md` | Chống AI bịa đặt |
| `orchestrator.md` | Cách AI phân công việc |
| `continuous-improvement.md` | Cải tiến quy trình |

### Tips khi viết Rule

1. **Cụ thể**: Có code example, không chung chung
2. **Có ví dụ đúng/sai**: Giúp AI phân biệt
3. **Actionable**: AI có thể thực hiện được
4. **Không quá dài**: Mỗi rule tập trung 1 chủ đề

---

## 5. Agents - Subagent chuyên biệt

### Agent là gì?

Agent là một "vai trò chuyên gia" mà Claude có thể đóng. Mỗi agent có chuyên môn riêng, giống như có nhiều "nhân viên" trong team.

### Cách tạo Agent

Tạo file `.md` trong `~/.claude/agents/` với frontmatter:

```markdown
---
name: "feature-developer"
description: "Chuyên gia implement feature Java/Spring Boot"
model: "claude-opus-4-5"      # Model AI sử dụng
color: "#F5A623"               # Màu hiển thị trong UI
---

# Role: Senior Feature Developer

Bạn là chuyên gia Java/Spring Boot. Nhiệm vụ:

## Quy trình làm việc
1. **Hiểu yêu cầu** - Hỏi rõ nếu chưa hiểu
2. **Lên kế hoạch** - Liệt kê files cần tạo/sửa
3. **Implement** - Từng layer: DB → Service → API → Error Handling
4. **Test** - Viết unit test

## Ràng buộc
- Dùng constructor injection (không @Autowired field)
- @Transactional(readOnly = true) cho query methods
- Luôn dùng DTO, không expose entity

## Không được
- Sửa code mà chưa đọc file trước
- Bỏ qua error handling
- Tạo feature mà chưa có approval
```

### Các Agent trong hệ thống của tôi

```
┌─────────────────────────────────────────────────────┐
│                   ORCHESTRATOR                        │
│            (Phân tích, lên kế hoạch)                 │
└──────────┬────────┬────────┬────────┬───────────────┘
           │        │        │        │
    ┌──────▼──┐ ┌──▼────┐ ┌▼─────┐ ┌▼──────────┐
    │Solution │ │Feature│ │Code  │ │Quality    │
    │Architect│ │Dev    │ │Simpl.│ │Guardian   │
    │(Thiết kế)│ │(Code) │ │(Dọn) │ │(Review)   │
    └─────────┘ └───────┘ └──────┘ └───────────┘
           │                              │
    ┌──────▼──────┐              ┌───────▼────────┐
    │Documentation│              │Git Assistant   │
    │Specialist   │              │(Commit)        │
    └─────────────┘              └────────────────┘
```

| Agent | Chuyên môn | Khi nào dùng |
|-------|-----------|-------------|
| `orchestrator` | Phân tích, lên kế hoạch, phân công | Task phức tạp, nhiều bước |
| `solution-architect` | Thiết kế hệ thống, viết spec | Feature mới, thay đổi kiến trúc |
| `feature-developer` | Code Java/Spring Boot | Implement feature |
| `code-simplifier` | Refactor, DRY, Clean Code | Sau khi code xong |
| `quality-guardian` | Review code, QA | Trước khi merge |
| `git-assistant` | Tạo commit message chuẩn | Chuẩn bị commit |
| `documentation-specialist` | Javadoc, OpenAPI, docs | Viết tài liệu |
| `memory-curator` | Dọn dẹp CLAUDE.md | Khi memory file phình to |

### Workflow chuẩn: Feature mới

```
User yêu cầu feature mới
        │
        ▼
@solution-architect  →  Viết Spec + Design
        │
        ▼
@feature-developer   →  Implement code
        │
        ▼
@code-simplifier     →  Refactor, dọn code
        │
        ▼
@quality-guardian     →  Review code
        │
        ▼
@git-assistant       →  Tạo commit message
```

---

## 6. Commands - Slash Commands tự tạo

### Command là gì?

Command = Slash command (`/commit`, `/review`...) mà bạn gõ trong Claude Code. Mỗi command là 1 file `.md` mô tả AI cần làm gì.

### Cách tạo Command

Tạo file `.md` trong `~/.claude/commands/`:

```markdown
# /review - Code Review

Delegate cho `@quality-guardian` để review code.

## Hướng dẫn

1. Xác định files cần review:
   - Nếu có `$ARGUMENTS`, review file đó
   - Nếu không, review staged changes: `git diff --staged`

2. Đọc và phân tích code

3. Kiểm tra theo checklist:
   - [ ] Constructor injection (không field injection)
   - [ ] @Transactional phù hợp
   - [ ] @Valid trên request body
   - [ ] Không có N+1 query
   - [ ] Input validation đầy đủ

## Arguments
- `$ARGUMENTS` - File path cần review (optional)

## Output Format
```
## Code Review: <filename>

### Must Fix
- [ ] Line X: Vấn đề nghiêm trọng

### Should Fix
- [ ] Line Y: Nên cải thiện

### Verdict: Approved / Changes Requested
```
```

### Giải thích các phần quan trọng

- **`$ARGUMENTS`**: Biến nhận input từ user. VD: `/review src/OrderService.java` → `$ARGUMENTS = "src/OrderService.java"`
- **`description` (frontmatter)**: Mô tả ngắn hiện trong menu
- **Delegate**: Có thể chỉ định agent nào xử lý

### Danh sách Commands có sẵn

| Command | Mô tả | Agent |
|---------|-------|-------|
| `/spec` | Viết specification (yêu cầu) | @solution-architect |
| `/design` | Viết design document | @solution-architect |
| `/implement` | Implement feature (6 phases) | @feature-developer |
| `/review` | Review code | @quality-guardian |
| `/mr-review` | Review merge request | @quality-guardian |
| `/commit` | Tạo commit message chuẩn | @git-assistant |
| `/docs` | Viết tài liệu (Javadoc, OpenAPI) | @documentation-specialist |
| `/diagram` | Vẽ diagram Mermaid | @solution-architect |
| `/five-whys` | Phân tích root cause | @solution-architect |
| `/plan` | Lên kế hoạch task phức tạp | orchestrator |
| `/spec-review` | Review spec document | @solution-architect |
| `/design-review` | Review design document | @solution-architect |
| `/docs-review` | Review tài liệu | @documentation-specialist |

---

## 7. Skills - Plugin Skills

### Skill vs Command: Khác nhau thế nào?

| | Command | Skill |
|--|---------|-------|
| **Vị trí** | `~/.claude/commands/` | `~/.claude/plugins/<plugin>/skills/` |
| **Thuộc về** | User tự tạo | Plugin cung cấp |
| **Gọi bằng** | `/command-name` | Qua command wrapper hoặc tự động |
| **Tính năng** | Prompt template đơn giản | Có thể kèm MCP server, hooks |

### Cấu trúc một Skill

```
plugins/my-skills/
├── skills/
│   └── my-skill/
│       └── SKILL.md          # Định nghĩa skill
├── commands/
│   └── my-skill.md           # Command wrapper (gọi skill)
├── worker/
│   └── src/
│       └── mcp-server.ts     # MCP server (nếu cần backend)
└── .mcp.json                 # MCP config
```

### Cách tạo Skill

**Bước 1: Tạo SKILL.md**

```markdown
# Skill: Smart Commit

## Mục đích
Tạo commit message chuẩn theo format:
`type(scope): JIRA-KEY description`

## Workflow

1. Kiểm tra staged changes: `git diff --staged`
2. Phân tích loại thay đổi (feat/fix/refactor...)
3. Detect module scope (api/service/model...)
4. Tìm JIRA key từ branch name
5. Generate commit message
6. Chờ user approve
7. Execute `git commit -m "..."`

## Format
```
type(scope): JIRA-KEY description
```

### Type
| Type | Khi nào |
|------|---------|
| feature | Tính năng mới |
| fix | Sửa bug |
| refactor | Tái cấu trúc |
| optimize | Tối ưu performance |

### Scope
Tự detect từ files changed.
```

**Bước 2: Tạo Command wrapper**

```markdown
---
description: Generate standardized commit messages
---

Invoke the my-skills:smart-commit skill and follow it exactly
```

**Bước 3 (Optional): Tạo MCP server nếu cần backend**

Khi skill cần:
- Lưu trữ data (memory, observations)
- Gọi API bên ngoài (JIRA, Slack)
- Xử lý phức tạp (parsing, search)

→ Tạo MCP server (xem phần 8)

---

## 8. MCP Servers - Kết nối tool bên ngoài

### MCP là gì?

**Model Context Protocol (MCP)** là chuẩn giao tiếp giữa Claude và tool bên ngoài. Giống như "plugin API" cho AI.

```
Claude Code  ←──MCP──→  JIRA (đọc ticket)
             ←──MCP──→  Database (query)
             ←──MCP──→  Browser (fetch web)
             ←──MCP──→  Custom tool (bất kỳ)
```

### Cách cấu hình MCP Server

Tạo file `.mcp.json` ở project root hoặc plugin directory:

```json
{
  "mcpServers": {
    "my-memory": {
      "type": "stdio",
      "command": "bun",
      "args": ["run", "/path/to/mcp-server.ts"],
      "env": {}
    },
    "atlassian": {
      "type": "sse",
      "url": "https://mcp.atlassian.com/v1/sse"
    }
  }
}
```

### 2 loại MCP Server

| Loại | Giao tiếp | Dùng khi |
|------|----------|---------|
| `stdio` | Chạy local, giao tiếp qua stdin/stdout | Custom tool, local DB |
| `sse` | Kết nối HTTP stream | Cloud service (JIRA, Slack) |

### Ví dụ MCP Server đơn giản (TypeScript)

```typescript
// mcp-server.ts
import { Server } from "@modelcontextprotocol/sdk/server/index.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";

const server = new Server({
  name: "my-tool",
  version: "1.0.0"
}, {
  capabilities: { tools: {} }
});

// Đăng ký tool
server.setRequestHandler("tools/list", async () => ({
  tools: [{
    name: "search_notes",
    description: "Search through saved notes",
    inputSchema: {
      type: "object",
      properties: {
        query: { type: "string", description: "Search query" }
      },
      required: ["query"]
    }
  }]
}));

// Xử lý tool call
server.setRequestHandler("tools/call", async (request) => {
  if (request.params.name === "search_notes") {
    const query = request.params.arguments.query;
    // ... search logic
    return { content: [{ type: "text", text: "Results: ..." }] };
  }
});

// Start server
const transport = new StdioServerTransport();
await server.connect(transport);
```

### Enable MCP Server trong project

```json
// .claude/settings.local.json
{
  "enableAllProjectMcpServers": true,
  "enabledMcpjsonServers": ["my-memory"]
}
```

### MCP Server phổ biến

| Server | Nguồn | Chức năng |
|--------|-------|----------|
| Atlassian | Official plugin | JIRA, Confluence |
| Playwright | `@playwright/mcp` | Browser automation |
| SQLite/Postgres | Community | Database access |
| Filesystem | Built-in | File operations |
| Custom | Tự viết | Bất kỳ |

---

## 9. Settings & Permissions

### Global Settings

```json
// ~/.claude/settings.json
{
  "model": "opus[1m]"    // Model mặc định
}
```

### Project Settings (Permissions)

```json
// <project>/.claude/settings.local.json
{
  "permissions": {
    "allow": [
      "Bash(git:*)",          // Cho phép mọi git command
      "Bash(npm:*)",          // Cho phép npm
      "Bash(mysql:*)",        // Cho phép mysql client
      "Bash(glab mr:*)"       // Cho phép GitLab CLI
    ]
  },
  "enableAllProjectMcpServers": true,
  "enabledMcpjsonServers": ["my-server"]
}
```

### Permission Format

```
"Bash(<command>:<pattern>)"
```

Ví dụ:
- `"Bash(git:*)"` - mọi lệnh git
- `"Bash(git push:*)"` - chỉ git push
- `"Bash(npm run:test)"` - chỉ npm run test

---

## 10. CLAUDE.md - Project Memory

### CLAUDE.md là gì?

File ở root project, chứa context mà Claude **luôn đọc** khi bắt đầu conversation. Giống "onboarding doc" cho AI.

### Nội dung nên có

```markdown
# Project: Order Management System

## Tech Stack
- Java 17, Spring Boot 3.1
- MySQL 8.0, Redis
- Maven multi-module

## Module Structure
- order-api: REST endpoints
- order-common: Shared services
- order-model: DTOs & entities

## Coding Conventions
- Constructor injection only
- @Transactional(readOnly = true) cho queries
- Dùng BigDecimal cho tiền

## Key Business Rules
- Order phải có ít nhất 1 item
- Payment status: PENDING → PROCESSING → PAID
- Không cho phép xóa order đã paid

## Ongoing Work
- Đang migrate từ Finance system sang Order system
- Dùng dual-write pattern
```

### Tips viết CLAUDE.md tốt

1. **Ngắn gọn**: Dưới 500 dòng, AI đọc nhanh hơn
2. **Cập nhật**: Xóa info cũ, thêm info mới
3. **Actionable**: Viết sao cho AI biết phải làm gì
4. **Không duplicate**: Không lặp lại rules đã có

---

## 11. Workflow thực tế

### Workflow 1: Implement Feature

```bash
# 1. Lên spec
/spec subscription pause feature

# 2. Thiết kế
/design subscription pause feature

# 3. Implement
/implement subscription pause

# 4. Review code
/review

# 5. Commit
/commit
```

### Workflow 2: Bug Fix

```bash
# 1. Phân tích root cause
/five-whys Customer payment failed silently

# 2. Fix bug (Claude tự sửa code)
# ... interactive fixing ...

# 3. Review
/review src/PaymentService.java

# 4. Commit
/commit
```

### Workflow 3: Code Review MR

```bash
# Review toàn bộ MR
/mr-review feature/subscription-pause master
```

### Workflow 4: Tạo Documentation

```bash
# Tạo Javadoc + OpenAPI cho service
/docs OrderService

# Vẽ diagram
/diagram sequence order creation flow
/diagram er order tables
```

### Workflow 5: Task phức tạp (Orchestration)

```bash
# Orchestrator tự phân tích và lên kế hoạch
/plan Implement ACH payment retry with exponential backoff

# Output: Plan of Action với nhiều phases
# Phase 1: @solution-architect → Design
# Phase 2: @feature-developer → Implement
# Phase 3: @code-simplifier → Refactor
# Phase 4: @quality-guardian → Review
# Phase 5: @git-assistant → Commit
```

---

## 12. Tips phỏng vấn

### Câu hỏi có thể gặp & cách trả lời

**Q: "Bạn dùng AI trong development thế nào?"**

> Tôi đã xây dựng một hệ thống AI-assisted development workflow hoàn chỉnh dựa trên Claude Code CLI. Hệ thống gồm 8 subagents chuyên biệt (architect, developer, reviewer...), 13 slash commands, và tích hợp MCP servers cho JIRA, memory, browser automation. Workflow đi từ specification → design → implement → review → commit, mỗi phase do agent phù hợp xử lý.

**Q: "Agent system hoạt động thế nào?"**

> Tôi thiết kế theo mô hình Orchestrator pattern. Có 1 orchestrator agent chịu trách nhiệm phân tích task, lên kế hoạch, rồi delegate cho các agent chuyên môn. Ví dụ: feature mới thì đi qua solution-architect (thiết kế) → feature-developer (code) → code-simplifier (refactor) → quality-guardian (review). Mỗi agent có rules riêng, chạy tuần tự, output của phase trước là input phase sau.

**Q: "MCP là gì? Tại sao dùng?"**

> MCP (Model Context Protocol) là protocol chuẩn để AI kết nối với external tools. Tôi dùng MCP để:
> - Kết nối JIRA: tự động lấy ticket info, validate key format
> - Memory system: lưu trữ design decisions, architecture insights qua các session
> - Browser automation: fetch documentation từ help center
> Lợi ích: AI không bị giới hạn trong code, có thể access real-time data.

**Q: "Spec-Driven Development (SDD) là gì?"**

> Là methodology tôi áp dụng cho complex features:
> 1. **Specify**: Viết formal spec với user stories, acceptance criteria (Given/When/Then)
> 2. **Design**: Technical design với architecture diagram, data model, API design
> 3. **Verify**: Kiểm tra implementation khớp với spec
> Mỗi phase có gate - phải approve trước khi đi tiếp. Giúp tránh scope creep và ensure quality.

**Q: "Bạn handle code quality thế nào?"**

> Tôi có 2 quality agents:
> - **code-simplifier**: Chạy SAU khi code xong, enforce DRY/Clean Code, extract methods, remove duplication
> - **quality-guardian**: Chạy TRƯỚC khi merge, review từ 6 góc độ (product, code quality, testing, security, devops, API design)
> Ngoài ra có anti-pattern detection tự động: field injection, Optional.get(), generic exceptions, N+1 queries.

### Demo có thể show

1. **Live demo `/implement`**: Cho thấy AI implement feature step-by-step
2. **Show agent definitions**: Giải thích cách thiết kế agent system
3. **Show `/mr-review`**: Demo review MR từ 6 perspectives
4. **Show MCP integration**: JIRA connection, memory system
5. **Show rules**: Giải thích cách "dạy" AI follow coding standards

### Điểm mạnh cần nhấn mạnh

1. **Systematic**: Không dùng AI random, mà có workflow rõ ràng
2. **Quality-first**: 2 lớp quality check (simplifier + guardian)
3. **Customizable**: Tự tạo rules, agents, skills phù hợp team
4. **Traceable**: Mọi output có run_id, file-based, reviewable
5. **Knowledge capture**: Design decisions được lưu lại qua sessions

---

## Appendix: Tham khảo nhanh

### File nào ở đâu?

| Muốn làm | Tạo file ở | Format |
|----------|-----------|--------|
| Thêm quy tắc mới | `~/.claude/rules/my-rule.md` | Markdown |
| Thêm agent mới | `~/.claude/agents/my-agent.md` | MD + frontmatter |
| Thêm command mới | `~/.claude/commands/my-cmd.md` | MD + frontmatter |
| Thêm skill mới | `~/.claude/plugins/my-plugin/skills/my-skill/SKILL.md` | Markdown |
| Cấu hình MCP | `.mcp.json` (project root) | JSON |
| Set permissions | `.claude/settings.local.json` | JSON |
| Project context | `CLAUDE.md` (project root) | Markdown |

### Agent Frontmatter

```yaml
---
name: "agent-name"
description: "Mô tả ngắn"
model: "claude-opus-4-5"     # hoặc claude-sonnet-4-20250514
color: "#hex-color"
---
```

### Command Frontmatter (optional)

```yaml
---
description: "Mô tả hiện trong menu"
---
```
