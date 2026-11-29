-- M02 consent step: "I'm 16 or older" is recorded like the other sign-up choices, as an insert-only consent row
-- (kind age_confirmed, policy version e.g. 'age-16-2026-11', so a later age rule shows which one the user confirmed).
-- V003 is never edited: replace its CHECK with one that also allows the new kind.
ALTER TABLE identity.consents DROP CONSTRAINT consents_kind_check;
ALTER TABLE identity.consents ADD CONSTRAINT consents_kind_check
    CHECK (kind IN ('health_ai', 'analytics', 'ad_tracking', 'push', 'terms', 'privacy', 'marketing_email',
                    'age_confirmed'));
