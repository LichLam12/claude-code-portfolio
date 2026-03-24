# /diagram - Generate Mermaid Diagram

Delegate to `@solution-architect` for diagram generation.

## Instructions

1. Parse: `<type> <subject>`
2. Analyze codebase for relevant classes/flows
3. Generate Mermaid diagram

## Supported Types

| Type | Use For |
|------|---------|
| `sequence` | API flows, method calls |
| `class` | Service relationships |
| `er` | Database tables |
| `flow` | Business logic, decisions |
| `component` | System architecture |

## Arguments

- `$ARGUMENTS` - Format: `<type> <subject>`

## Examples

```bash
/diagram sequence order creation flow
/diagram er order tables
/diagram class OrderService dependencies
/diagram flow payment processing
/diagram component system architecture
```
