-- TuxunChat schema v17 — double-tap-avatar verb (§76.5)
--
-- One small addition: profiles.pat_verb holds the account's chosen
-- pat action verb (a stable key: pat / hug / poke / pinch / look).
-- It is the target's setting, snapshotted into the pat envelope by
-- whoever pats them — the twin of pat_suffix (schema-v10).
--
-- This project grants profiles UPDATE per column (v5), so the new
-- column needs its own column-level grant in the same file —
-- without it every verb save answers 42501 (the v15 lesson).
-- The app fails soft until this runs: the verb editor reports
-- "server needs one more step" and pats keep the default verb.

alter table public.profiles
    add column if not exists pat_verb text;

grant update (pat_verb) on public.profiles to authenticated;

-- Verification (run after the above; both must come back true):
select has_column_privilege('authenticated', 'public.profiles', 'pat_verb', 'SELECT') as can_read_verb,
       has_column_privilege('authenticated', 'public.profiles', 'pat_verb', 'UPDATE') as can_write_verb;
