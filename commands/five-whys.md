# /five-whys - Root Cause Analysis

Delegate to `@solution-architect` for Five Whys analysis.

## Instructions

1. Accept problem statement from `$ARGUMENTS`
2. Conduct 5 levels of "Why?"
3. Investigate codebase for evidence
4. Identify root cause
5. Develop solutions

## Arguments

- `$ARGUMENTS` - Problem statement

## Output

```
## Five Whys Analysis

### Problem: <description>

| # | Why? | Answer |
|---|------|--------|
| 1 | Why is X happening? | Because A |
| 2 | Why did A happen? | Because B |
| 3 | Why did B happen? | Because C |
| 4 | Why did C happen? | Because D |
| 5 | Why did D happen? | **Root Cause: E** |

### Root Cause
<Clear statement>

### Solutions
**Immediate Fix:** <action>
**Preventive Measures:** <systemic improvement>

### Related Files
- path/to/file1.java
- path/to/file2.java
```
