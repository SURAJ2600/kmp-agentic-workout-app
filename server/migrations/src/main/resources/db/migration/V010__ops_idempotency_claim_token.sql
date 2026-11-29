-- M09: a fencing token per idempotency claim (docs/plans/M09-ai-gateway.md, S1). Every claim (first insert or a
-- takeover after the 2-minute lease) writes a fresh random claim_token; complete/release only touch the row while it
-- still carries THEIR token. So a slow request whose claim was taken over can no longer delete or overwrite the new
-- owner's row. Nullable: rows from before this migration are finished or expire within 24 hours.
ALTER TABLE ops.idempotency_keys ADD COLUMN claim_token uuid;
