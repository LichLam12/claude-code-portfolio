# API Design Standards - Python/FastAPI

## Project Structure

```
app/
├── main.py              # FastAPI app, middleware
├── api/
│   ├── v1/
│   │   ├── orders.py    # Order endpoints
│   │   └── users.py     # User endpoints
│   └── deps.py          # Shared dependencies
├── models/              # SQLAlchemy models
├── schemas/             # Pydantic schemas
├── services/            # Business logic
├── repositories/        # Database access
└── core/
    ├── config.py        # Settings
    └── exceptions.py    # Custom exceptions
```

## Endpoint Pattern

```python
from fastapi import APIRouter, Depends, HTTPException, status
from app.schemas.order import OrderCreate, OrderResponse
from app.services.order import OrderService

router = APIRouter(prefix="/api/v1/orders", tags=["orders"])

@router.get("/", response_model=list[OrderResponse])
async def list_orders(
    status: str | None = None,
    page: int = 1,
    size: int = 20,
    service: OrderService = Depends(),
):
    return await service.find_all(status=status, page=page, size=size)

@router.post("/", response_model=OrderResponse, status_code=201)
async def create_order(
    request: OrderCreate,
    service: OrderService = Depends(),
):
    return await service.create(request)

@router.get("/{order_id}", response_model=OrderResponse)
async def get_order(order_id: int, service: OrderService = Depends()):
    order = await service.find_by_id(order_id)
    if not order:
        raise HTTPException(status_code=404, detail="Order not found")
    return order
```

## Pydantic Schemas

```python
from pydantic import BaseModel, Field
from datetime import datetime

class OrderCreate(BaseModel):
    customer_id: int = Field(..., description="Customer ID")
    items: list[OrderItemCreate] = Field(..., min_length=1)
    notes: str | None = Field(None, max_length=500)

class OrderResponse(BaseModel):
    id: int
    order_code: str
    status: str
    total_amount: Decimal
    created_at: datetime

    model_config = ConfigDict(from_attributes=True)
```

## Rules

- **Pydantic schemas** for all request/response (never return ORM models)
- **Dependency injection** via `Depends()`
- **Service layer** for business logic (not in endpoints)
- **Repository pattern** for database access
- **Type hints** everywhere
- **Async** endpoints when doing I/O
