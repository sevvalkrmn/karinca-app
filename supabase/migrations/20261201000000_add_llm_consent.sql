-- Karınca — the AI-processing consent becomes optional and is stored on its own.
--
-- Until now the KVKK screen required both checkboxes (data storage AND sending
-- aggregated summaries to the LLM provider) and recorded them as one consent. KVKK
-- explicit consent must be freely given, so the AI part can no longer be a condition
-- for using the budgeting app itself: llm_consent_at is null when the user declined.
-- The weekly report job only processes users with llm_consent_at set.

alter table public.consents add column llm_consent_at timestamptz;

-- Every consent recorded before this migration came from a screen where AI processing
-- was mandatory, so those users did give it — at the same moment as the KVKK consent.
update public.consents set llm_consent_at = kvkk_consent_at where llm_consent_at is null;
