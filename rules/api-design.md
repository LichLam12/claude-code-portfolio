# API Design Standards - REST & Spring Boot

Standards for designing consistent, maintainable REST APIs.

## URL Structure

```
/api/v{version}/{resource}[/{id}][/{sub-resource}]
```

### Naming Conventions
- **Plural nouns** for resources: `/orders`, `/customers`
- **Lowercase with hyphens**: `/order-items`, not `/orderItems`
- **Path parameters** for identifiers: `/orders/{id}`
- **Query parameters** for filtering: `/orders?status=PENDING`

## HTTP Methods & Status Codes

| Method | Purpose | Status |
|--------|---------|--------|
| GET | Retrieve | 200 OK |
| POST | Create | 201 Created |
| PUT | Full update | 200 OK |
| PATCH | Partial update | 200 OK |
| DELETE | Remove | 204 No Content |

### Error Status Codes
| Code | When |
|------|------|
| 400 | Validation errors |
| 401 | Missing authentication |
| 403 | Not authorized |
| 404 | Resource not found |
| 409 | Business rule violation |
| 422 | Semantic validation failure |
| 500 | Unexpected error |

## Controller Pattern

```java
@RestController
@RequestMapping("/api/v2/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @GetMapping
    public ResponseEntity<Page<OrderResponse>> list(
            @RequestParam(required = false) String status,
            Pageable pageable) {
        return ResponseEntity.ok(orderService.findAll(status, pageable));
    }

    @PostMapping
    public ResponseEntity<OrderResponse> create(
            @Valid @RequestBody OrderCreateRequest request) {
        OrderResponse created = orderService.create(request);
        URI location = URI.create("/api/v2/orders/" + created.getId());
        return ResponseEntity.created(location).body(created);
    }
}
```

## Rules

- **Never expose entities** - Always use DTOs
- **Separate request/response DTOs** - `OrderCreateRequest`, `OrderResponse`
- **Always validate** - `@Valid` on `@RequestBody`
- **Pagination** for list endpoints
- **OpenAPI annotations** on all endpoints

## Checklist

- [ ] URL follows naming conventions
- [ ] Correct HTTP method and status code
- [ ] Request validation with `@Valid`
- [ ] Response uses DTO (not entity)
- [ ] Pagination for list endpoints
- [ ] OpenAPI annotations added
- [ ] Backward compatibility verified
