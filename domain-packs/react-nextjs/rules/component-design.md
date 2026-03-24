# Component Design Standards - React/Next.js

## Component Structure

```
src/
├── components/          # Shared/reusable components
│   ├── ui/              # Primitive UI (Button, Input, Modal)
│   ├── layout/          # Layout components (Header, Sidebar)
│   └── forms/           # Form components
├── features/            # Feature-based modules
│   └── orders/
│       ├── components/  # Feature-specific components
│       ├── hooks/       # Feature-specific hooks
│       ├── api/         # API calls
│       └── types/       # TypeScript types
├── hooks/               # Shared custom hooks
├── lib/                 # Utilities, helpers
└── types/               # Global types
```

## Component Rules

### Naming
- **PascalCase** for components: `OrderList.tsx`
- **camelCase** for hooks: `useOrders.ts`
- **kebab-case** for directories: `order-details/`

### Structure Pattern

```tsx
// 1. Imports
import { useState } from 'react';
import { Button } from '@/components/ui';
import type { Order } from '@/types';

// 2. Types
interface OrderCardProps {
  order: Order;
  onCancel?: (id: string) => void;
}

// 3. Component
export function OrderCard({ order, onCancel }: OrderCardProps) {
  // hooks first
  const [loading, setLoading] = useState(false);

  // handlers
  const handleCancel = async () => {
    setLoading(true);
    await onCancel?.(order.id);
    setLoading(false);
  };

  // render
  return (
    <div>
      <h3>{order.title}</h3>
      <Button onClick={handleCancel} loading={loading}>
        Cancel
      </Button>
    </div>
  );
}
```

### Rules

- **One component per file**
- **Named exports** (not default exports)
- **Props interface** defined above component
- **No business logic in components** - extract to hooks
- **Composition over prop drilling** - use Context or composition
- **Avoid `any` type** - use proper TypeScript types

### Custom Hooks Pattern

```tsx
// useOrders.ts
export function useOrders(filters?: OrderFilters) {
  const { data, error, isLoading } = useSWR(
    ['/api/orders', filters],
    fetcher
  );

  const cancelOrder = async (id: string) => {
    await api.post(`/api/orders/${id}/cancel`);
    mutate(); // revalidate
  };

  return { orders: data, error, isLoading, cancelOrder };
}
```

## Performance

- [ ] Heavy components wrapped with `React.memo`
- [ ] Expensive computations in `useMemo`
- [ ] Event handlers in `useCallback` when passed as props
- [ ] Images use `next/image` with proper sizing
- [ ] Dynamic imports for heavy components: `dynamic(() => import(...))`
- [ ] Lists have stable `key` props (not index)

## Anti-Patterns

```tsx
// BAD: Business logic in component
function OrderPage() {
  const [orders, setOrders] = useState([]);
  useEffect(() => {
    fetch('/api/orders').then(r => r.json()).then(setOrders);
  }, []);
  // 50 lines of filtering, sorting logic...
}

// GOOD: Extract to hook
function OrderPage() {
  const { orders, isLoading } = useOrders();
  return <OrderList orders={orders} loading={isLoading} />;
}
```

## Checklist

- [ ] Component is focused (single responsibility)
- [ ] Props are properly typed
- [ ] Loading and error states handled
- [ ] No unnecessary re-renders
- [ ] Accessible (aria labels, keyboard nav)
- [ ] Responsive design considered
