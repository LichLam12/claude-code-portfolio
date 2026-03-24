# Database Migration Standards - MySQL & Flyway

## Migration Naming

```
V{major}.{minor}.{patch}__{description}.sql

V1.0.0__create_order_table.sql
V1.0.1__add_status_column.sql
```

## Safe vs Unsafe Operations

### Safe (Online DDL - no blocking)
```sql
ALTER TABLE orders ADD COLUMN notes VARCHAR(500) NULL;
CREATE INDEX idx_orders_status ON orders(status);
ALTER TABLE orders ADD COLUMN priority INT DEFAULT 0;
```

### Unsafe (requires planning)
```sql
-- Changing column type (full table rebuild)
ALTER TABLE orders MODIFY COLUMN amount DECIMAL(12,4);

-- Adding NOT NULL without default
ALTER TABLE orders ADD COLUMN required_field VARCHAR(100) NOT NULL;
```

### Strategy for Unsafe Changes: Expand-Contract

```sql
-- Step 1: Add nullable (safe)
ALTER TABLE orders ADD COLUMN new_status VARCHAR(50) NULL;

-- Step 2: Backfill (batched)
UPDATE orders SET new_status = old_status WHERE new_status IS NULL LIMIT 10000;

-- Step 3: Add constraint (after backfill)
ALTER TABLE orders MODIFY COLUMN new_status VARCHAR(50) NOT NULL;

-- Step 4: Drop old (after code migration)
ALTER TABLE orders DROP COLUMN old_status;
```

## MySQL Best Practices

```sql
CREATE TABLE orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_code VARCHAR(50) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_orders_code (order_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

## Indexing Guidelines

- Primary key: Always `BIGINT AUTO_INCREMENT`
- Foreign keys: Always index the referencing column
- Composite indexes: High-cardinality columns first
- Max 5-6 indexes per table

## Checklist

- [ ] Migration tested with production-like data
- [ ] Rollback script prepared
- [ ] Large table changes scheduled off-peak
- [ ] App compatible with both old and new schema
