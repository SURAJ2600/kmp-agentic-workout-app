# M08 — Subscriptions, credits & paywall (built last, right before M19)

**Status:** ⏸ Deferred · **Launch?** Yes · **Started:** — · **Done:** —

**Done when:** A sandbox purchase unlocks access on both platforms, and a cancellation arrives through the webhook.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Stores
- [ ] Store subscription products and trials (plan structure and prices kept private)
- [ ] RevenueCat project + entitlements, Apple Small Business Program

### Backend / DB
- [ ] Next free migration billing: store_products, country_tiers, subscription_events, entitlement_state, cohorts, grants
- [ ] `GET /v1/access`, `POST /v1/billing/sync`, `POST /webhooks/revenuecat`
- [ ] `worker` service + daily billing reconcile (Cloud Scheduler)

### Android
- [ ] RevenueCat SDK, paywall, restore, subscription screen

### iOS
- [ ] Same in SwiftUI

### Web / Admin
- [ ] Plans, user subscription view, grants, cohorts

### Tests
- [ ] Webhook dedupe + recompute tests, access resolution order tests

### Credits (moved from M09, the owner 2026-11-25)
- [ ] Migration credits tables: credit_days, credit_ledger; reserve → settle / release, local-midnight reset, `402 credits_exhausted`
- [ ] Replace the dev-only `AccessPolicy` stand-in with subscription → credits
- [ ] Apps: "N credits left today" + warning at 10; paywall preview at companion entry (moved from M10)
- [ ] Admin: credit adjustments
- [ ] Concurrent reservation test

## Learn (try `/explain <topic>`)
- In-app subscriptions & RevenueCat
- Webhooks & ledgers
- Append-only tables
- Cloud Scheduler + worker

## Log
- 2026-11-25 — ⏸ Deferred: built last, right before M19 (the owner 2026-11-25)
