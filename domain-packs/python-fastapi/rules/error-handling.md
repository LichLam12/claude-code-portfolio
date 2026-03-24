# Error Handling - Python/FastAPI

## Exception Hierarchy

```python
# core/exceptions.py
from fastapi import HTTPException

class AppException(Exception):
    def __init__(self, code: str, message: str, status_code: int = 400):
        self.code = code
        self.message = message
        self.status_code = status_code

class NotFoundException(AppException):
    def __init__(self, resource: str, id: Any):
        super().__init__(
            code="NOT_FOUND",
            message=f"{resource} not found with id: {id}",
            status_code=404,
        )

class BusinessException(AppException):
    def __init__(self, code: str, message: str):
        super().__init__(code=code, message=message, status_code=409)
```

## Global Handler

```python
# main.py
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

app = FastAPI()

@app.exception_handler(AppException)
async def app_exception_handler(request: Request, exc: AppException):
    return JSONResponse(
        status_code=exc.status_code,
        content={
            "error_code": exc.code,
            "message": exc.message,
            "path": str(request.url),
        },
    )

@app.exception_handler(Exception)
async def unhandled_exception_handler(request: Request, exc: Exception):
    logger.error(f"Unhandled error: {exc}", exc_info=True)
    return JSONResponse(
        status_code=500,
        content={"error_code": "INTERNAL_ERROR", "message": "An unexpected error occurred"},
    )
```

## Logging

```python
import structlog

logger = structlog.get_logger()

# Good: structured context
logger.error("payment_failed", order_id=order_id, amount=amount, error=str(e))

# Bad: no context
logger.error("Error occurred")
```
