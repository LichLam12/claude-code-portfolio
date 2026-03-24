# /implement - Feature Implementation

Delegate to `@feature-developer` for systematic feature implementation.

## Instructions

1. Parse feature from `$ARGUMENTS`
2. Look for existing design in `doc/design/`
3. Plan implementation phases
4. Execute incrementally, verify each phase

## Phases

### Phase 1: Database
- Flyway migration file
- JPA entity
- Repository/DAO

### Phase 2: Service Layer
- Service interface + implementation
- @Transactional configuration
- Business logic with validation

### Phase 3: API Layer
- Request/Response DTOs
- Controller with @Valid
- OpenAPI annotations

### Phase 4: Error Handling
- Custom exceptions
- GlobalExceptionHandler updates

### Phase 5: Testing
- Unit tests (Mockito)
- Integration tests
- Controller tests

## Arguments

- `$ARGUMENTS` - Feature description

## Output

```
## Implementation: <Feature>

| Phase | Status | Files |
|-------|--------|-------|
| Database | ✅ | 2 files |
| Service | 🔄 | - |
| API | ⏳ | - |
| Error Handling | ⏳ | - |
| Testing | ⏳ | - |
```
