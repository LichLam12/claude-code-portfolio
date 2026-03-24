# Project: Order Management System

## Tech Stack
- Java 17, Spring Boot 3.1
- MySQL 8.0, Redis, Kafka
- Maven multi-module
- Flyway for migrations

## Module Structure
- `order-api` - External REST endpoints
- `order-admin` - Admin panel APIs
- `order-common` - Shared services, DAOs
- `order-model` - DTOs & JPA entities
- `order-payment` - Payment integration
- `order-scheduler` - Scheduled jobs

## Coding Conventions
- Constructor injection only (no @Autowired field injection)
- @Transactional(readOnly = true) for query methods
- BigDecimal for all monetary values
- DTOs for API layer, never expose entities
- FetchType.LAZY for all @ManyToOne

## Key Business Rules
- Order must have at least 1 item
- Payment states: PENDING → PROCESSING → PAID → REFUNDED
- Cannot delete paid orders
- Idempotent payment operations required

## API Conventions
- URL: /api/v2/{resource}
- Plural nouns, lowercase-with-hyphens
- Always paginate list endpoints
- OpenAPI annotations on all endpoints
