# Minimal Solo Pack

Bộ skills tối thiểu cho side project / học công nghệ mới.

## Chỉ gồm 3 files:

```
~/.claude/
├── commands/
│   ├── commit.md        ← /commit: tạo commit chuẩn
│   └── review.md        ← /review: self-review code
└── rules/
    └── anti-hallucination.md  ← Chống AI bịa đặt
```

## Cài đặt

```bash
# Copy 3 files
cp commands/commit.md ~/.claude/commands/
cp commands/review.md ~/.claude/commands/
cp rules/anti-hallucination.md ~/.claude/rules/

# Tạo CLAUDE.md trong project (optional nhưng recommended)
cat > CLAUDE.md << 'EOF'
# My Project
- Tech: [your stack]
- Goal: [what you're building]
EOF
```

## Sử dụng

```bash
claude                    # Mở Claude Code
# ... code bình thường ...
/review                   # Review code trước khi commit
/commit                   # Tạo commit message chuẩn
```

Xong! Không cần agents, orchestrator, MCP hay gì phức tạp.
