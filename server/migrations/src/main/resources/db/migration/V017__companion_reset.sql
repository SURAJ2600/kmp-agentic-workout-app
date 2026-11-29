-- M17 S4: POST /v1/companion/reset (plan M17 §8, interfaces §1). The API deletes the caller's companion, chat and
-- conversation summary. Cards and reports go with their message, and memories keep their row with the link to the
-- message set NULL (V014): those foreign-key actions run as the table owner, so app_api needs nothing more for them.
-- Every delete filters by the token's uid in Kotlin (CompanionReset); nothing else gains DELETE.
GRANT DELETE ON companion.companions, companion.chat_messages, companion.conversation_summaries TO app_api;
-- `DELETE ... WHERE user_id = ?` must read the column it filters on; the summary text itself stays unreadable.
GRANT SELECT (user_id) ON companion.conversation_summaries TO app_api;
