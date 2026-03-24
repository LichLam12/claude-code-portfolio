# Error Handling Standards - Spring Boot

## Exception Hierarchy

```java
// Base exception
public abstract class BaseException extends RuntimeException {
    private final String errorCode;
    private final HttpStatus httpStatus;

    protected BaseException(String errorCode, String message, HttpStatus httpStatus) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }
}

// Domain exceptions
public class ResourceNotFoundException extends BaseException {
    public ResourceNotFoundException(String resourceType, Object id) {
        super("NOT_FOUND",
              String.format("%s not found with id: %s", resourceType, id),
              HttpStatus.NOT_FOUND);
    }
}

public class BusinessException extends BaseException {
    public BusinessException(String errorCode, String message) {
        super(errorCode, message, HttpStatus.CONFLICT);
    }
}
```

## Standard Error Response

```json
{
    "errorCode": "VALIDATION_ERROR",
    "message": "Request validation failed",
    "path": "/api/v2/orders",
    "timestamp": "2024-01-15T10:30:00",
    "fieldErrors": [
        { "field": "customerId", "message": "Required", "rejectedValue": null }
    ]
}
```

## Global Exception Handler

```java
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(BaseException.class)
    public ResponseEntity<ErrorResponse> handleBaseException(BaseException ex, HttpServletRequest request) {
        log.warn("Application exception: {} - {}", ex.getErrorCode(), ex.getMessage());
        return ResponseEntity.status(ex.getHttpStatus()).body(buildResponse(ex, request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        log.warn("Validation failed: {} errors", ex.getBindingResult().getFieldErrors().size());
        return ResponseEntity.badRequest().body(buildValidationResponse(ex, request));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unexpected error: {}", ex.getMessage(), ex);
        return ResponseEntity.status(500).body(buildGenericResponse(request));
    }
}
```

## Logging Guidelines

| Level | When | Example |
|-------|------|---------|
| ERROR | Unexpected failures | DB connection failure |
| WARN | Expected failures | Invalid request, auth failure |
| INFO | Business events | Order created, payment processed |
| DEBUG | Flow details | Method entry/exit |

## Rules

- Log **context** with every error: `log.error("Failed: orderId={}", orderId, ex)`
- **Never** log sensitive data (card numbers, passwords)
- Stack trace only for **unexpected** errors
- Use **specific** exceptions, not `catch (Exception e)`
