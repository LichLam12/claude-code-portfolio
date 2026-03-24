# /docs - Generate Documentation

Delegate to `@documentation-specialist` for documentation creation.

## Instructions

1. Parse target from `$ARGUMENTS`
2. Identify doc type needed: Javadoc / OpenAPI / Markdown
3. Analyze the target code
4. Generate documentation
5. **Request approval before saving**

## Arguments

- `$ARGUMENTS` - Class name, file path, or component to document

## Documentation Types

- **Javadoc**: For classes and methods
- **OpenAPI**: For REST endpoints (@Operation, @ApiResponse)
- **Markdown**: For architecture and features
