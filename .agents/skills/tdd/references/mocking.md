# When to Mock

Mock at **system boundaries** only:
- External APIs (payment, email, webhooks)
- Databases (when an in-process/ephemeral real DB is impractical — prefer a real test DB for SQL/tx invariants)
- Time and randomness (prefer deterministic virtual clocks/seeds)
- Filesystem (when isolation warrants it)

Do NOT mock:
- Your own classes or modules
- Internal collaborators
- Anything you control

Ground every boundary mock in an independent source of truth (recorded response, schema/types, vendor docs, or contract test) to prevent **mock drift**.

## Designing for Mockability

**1. Inject external dependencies instead of instantiating them internally:**

```typescript
// Easy to test
function processPayment(order: Order, paymentClient: PaymentClient) {
  return paymentClient.charge(order.total);
}

// Hard to test
function processPayment(order: Order) {
  const client = new StripeClient(process.env.STRIPE_KEY);
  return client.charge(order.total);
}
```

**2. Prefer SDK-style interfaces over generic fetchers:**

```typescript
// GOOD: Each operation is independently mockable and typed
const api = {
  getUser: (id: string) => fetch(`/users/${id}`),
  getOrders: (userId: string) => fetch(`/users/${userId}/orders`),
  createOrder: (data: NewOrder) => fetch("/orders", { method: "POST", body: JSON.stringify(data) }),
};

// BAD: Mocking requires conditional routing inside the mock
const api = {
  fetch: (endpoint: string, options?: RequestInit) => fetch(endpoint, options),
};
```
