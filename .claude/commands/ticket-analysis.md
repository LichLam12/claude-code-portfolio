# Skill: Ticket Analysis & Response

Analyze customer-reported issues through codebase investigation and generate structured responses for support teams.

## Purpose

Bridge the gap between technical investigation and customer communication. Produce responses that support teams can use directly.

## Workflow

### 1. Understand the Issue
- Parse symptoms from the ticket description
- Identify affected modules and business domains
- Determine reproduction conditions

### 2. Codebase Analysis (Core Step)
1. **Locate relevant code** based on issue description
2. **Analyze root cause** through code review
3. **Classify issue type**: Bug / Feature Request / By Design / Usage Question / Configuration
4. **Assess impact**: scope, severity, duration

### 3. Bug Impact Assessment
- Use git history to find when the issue was introduced
- Determine affected user groups
- Assess severity (Critical/High/Medium/Low)

### 4. Generate Response

## Response Template

```markdown
**Hi Support Team,**

#### 1. Issue Type
[Bug / Feature Request / By Design / Usage Question / Configuration]
**Rationale**: [why classified this way]

#### 2. Root Cause (Customer-Friendly)
**Observed Behavior**: [what the customer sees]
**Cause**: [plain language explanation]
**Suggested Response to Customer**:
> [paragraph for direct customer communication]

#### 3. Solution
**Technical Approach**: [specific fix method]
**Customer Communication**: [what they'll see after fix]

#### 4. Impact Assessment
- **Affected Modules**: [list]
- **Affected Users**: [scope]
- **Severity**: [Critical/High/Medium/Low]
- **Duration**: [since when, how long]

#### 5. Workaround
[Steps support can guide customer through, if available]

#### 6. Timeline
| Phase | Date | Notes |
|-------|------|-------|
| Fix | [date] | |
| Release | [date] | |
```

## Language Guidelines

**For customers**: Plain language, no technical jargon
- Bad: "The database query timed out"
- Good: "Due to the large data volume, the system needed extra processing time"

**For support team**: Include necessary technical details
