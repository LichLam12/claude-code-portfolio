# State Management Standards - React/Next.js

## State Decision Tree

```
Cần state? → Chỉ trong 1 component? → useState
           → Chia sẻ giữa parent-child? → Props / Composition
           → Chia sẻ giữa siblings? → Lift state up
           → Chia sẻ global (auth, theme)? → Context
           → Server data (API response)? → SWR / React Query
           → Complex client state? → Zustand / Redux
```

## Rule: Server State vs Client State

| Loại | Tool | Ví dụ |
|------|------|-------|
| Server state | SWR / React Query | Orders, users, products |
| Client state | useState / Zustand | UI state, form state, filters |
| URL state | useSearchParams | Pagination, search query |
| Global client | Context / Zustand | Auth, theme, sidebar open |

**Nguyên tắc**: Server state KHÔNG để trong Redux/Zustand. Dùng SWR/React Query.

## Server State Pattern (SWR)

```tsx
// api/orders.ts
export function useOrders(page: number) {
  return useSWR(`/api/orders?page=${page}`, fetcher, {
    revalidateOnFocus: false,
    dedupingInterval: 5000,
  });
}

export function useOrder(id: string) {
  return useSWR(id ? `/api/orders/${id}` : null, fetcher);
}
```

## Client State Pattern (Zustand)

```tsx
// stores/ui-store.ts
import { create } from 'zustand';

interface UIStore {
  sidebarOpen: boolean;
  toggleSidebar: () => void;
}

export const useUIStore = create<UIStore>((set) => ({
  sidebarOpen: true,
  toggleSidebar: () => set((s) => ({ sidebarOpen: !s.sidebarOpen })),
}));
```

## Form State

```tsx
// Use react-hook-form for complex forms
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';

const schema = z.object({
  name: z.string().min(1, 'Required'),
  email: z.string().email('Invalid email'),
});

function CreateOrderForm() {
  const { register, handleSubmit, formState: { errors } } = useForm({
    resolver: zodResolver(schema),
  });

  return (
    <form onSubmit={handleSubmit(onSubmit)}>
      <input {...register('name')} />
      {errors.name && <span>{errors.name.message}</span>}
    </form>
  );
}
```

## Anti-Patterns

- **Fetching in useEffect + useState** → Use SWR/React Query
- **Prop drilling 3+ levels** → Use Context or composition
- **Global state for everything** → Only for truly global data
- **Syncing server state to client state** → Let SWR manage it
