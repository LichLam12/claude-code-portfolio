# Error Handling - React/Next.js

## Error Boundary

```tsx
// components/ErrorBoundary.tsx
'use client';

import { Component, type ReactNode } from 'react';

interface Props {
  children: ReactNode;
  fallback?: ReactNode;
}

interface State {
  hasError: boolean;
  error?: Error;
}

export class ErrorBoundary extends Component<Props, State> {
  state: State = { hasError: false };

  static getDerivedStateFromError(error: Error): State {
    return { hasError: true, error };
  }

  componentDidCatch(error: Error, info: React.ErrorInfo) {
    console.error('ErrorBoundary caught:', error, info);
    // Send to error tracking (Sentry, etc.)
  }

  render() {
    if (this.state.hasError) {
      return this.props.fallback ?? <DefaultErrorUI error={this.state.error} />;
    }
    return this.props.children;
  }
}
```

## Next.js Error Files

```
app/
├── error.tsx          # Route-level error UI
├── not-found.tsx      # 404 page
├── loading.tsx        # Loading UI
└── orders/
    ├── error.tsx      # Orders-specific error
    └── loading.tsx    # Orders-specific loading
```

## API Error Handling

```tsx
// lib/api.ts
class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function fetcher<T>(url: string): Promise<T> {
  const res = await fetch(url);
  if (!res.ok) {
    throw new ApiError(res.status, await res.text());
  }
  return res.json();
}

// In component
function OrderPage() {
  const { data, error } = useOrders();

  if (error instanceof ApiError && error.status === 404) {
    return <NotFound />;
  }
  if (error) {
    return <ErrorMessage error={error} />;
  }
  return <OrderList orders={data} />;
}
```

## Rules

- Every data-fetching component handles: **loading**, **error**, **empty**, **success**
- Use Error Boundaries for unexpected crashes
- Use `error.tsx` for route-level errors (Next.js)
- Never swallow errors silently
- Log errors to tracking service in production
