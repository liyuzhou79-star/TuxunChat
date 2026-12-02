-- TuxunChat schema v20 — profile music card (§87)
--
-- One feature, two server parts:
--   1) profiles gains four music columns (title / file path /
--      cover path / duration seconds). NULL music_path means "no
--      song set" — the capsule simply does not render.
--   2) a NEW private storage bucket `avatars` for the music files.
--      Correction found while building (§87.0): the design draft
--      assumed an `avatars` bucket already existed and that avatars
--      lived there. They do not — there is no `avatars` bucket on
--      the server at all; avatars and covers actually live in the
--      `moments` bucket (schema-v2), whose read policy only admits
--      the owner and accepted friends. So this file creates the
--      bucket the draft described, with the read width the feature
--      promises: any logged-in user may read a music file (the same
--      width as the profile row itself), while only the owner may
--      write or delete under their own `<uid>/` folder. Avatars and
--      covers stay in `moments` — nothing is migrated.
--
-- Long-term storage, NOT the 7-day chat-media policy: music is
-- part of the profile, like an avatar. cleanup_old_media only
-- deletes from `chat-images` (7 days) and the moments bucket's
-- expired media — it never touches the `avatars` bucket, so no
-- change to the cleanup function is needed. One song per person,
-- fixed churn: replacing or deleting a song deletes the old file,
-- so total size stays ~ users x one song.
--
-- This project grants profiles UPDATE per column (v5), so the new
-- columns need their own column-level grant in the same file —
-- without it every music save answers 42501 (the v15 lesson).
-- The app fails soft until this runs: the settings page reports
-- "the server needs one more step" and profile pages treat the
-- song as unset.

-- ---------- §1 profiles: four music columns ----------

alter table public.profiles
    add column if not exists music_title text,
    add column if not exists music_path text,
    add column if not exists music_cover_path text,
    add column if not exists music_duration_s integer;

grant update (music_title, music_path, music_cover_path, music_duration_s)
    on public.profiles to authenticated;

-- ---------- §2 storage bucket `avatars` (private) ----------
-- Path conventions (client-side, MusicRepository): the owner id
-- is the first folder segment, exactly like the moments bucket:
--   <uid>/music-<epochMs>.mp3
--   <uid>/music-cover-<epochMs>.jpg
-- Fresh names per upload: the bucket has no UPDATE policy, so
-- replacing a song uploads a new file and deletes the old one
-- after the profile row points at the new path.

insert into storage.buckets (id, name, public)
values ('avatars', 'avatars', false)
on conflict (id) do nothing;

drop policy if exists "avatars_insert" on storage.objects;
create policy "avatars_insert" on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'avatars'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "avatars_read" on storage.objects;
create policy "avatars_read" on storage.objects
  for select to authenticated
  using (bucket_id = 'avatars');

drop policy if exists "avatars_delete" on storage.objects;
create policy "avatars_delete" on storage.objects
  for delete to authenticated
  using (
    bucket_id = 'avatars'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

-- ---------- §3 verification (run after the above) ----------
-- All four column checks must come back true, the bucket row must
-- exist, and the three policies must be listed.

select has_column_privilege('authenticated', 'public.profiles', 'music_title', 'SELECT') as title_read,
       has_column_privilege('authenticated', 'public.profiles', 'music_title', 'UPDATE') as title_write,
       has_column_privilege('authenticated', 'public.profiles', 'music_path', 'SELECT') as path_read,
       has_column_privilege('authenticated', 'public.profiles', 'music_path', 'UPDATE') as path_write,
       has_column_privilege('authenticated', 'public.profiles', 'music_cover_path', 'SELECT') as cover_read,
       has_column_privilege('authenticated', 'public.profiles', 'music_cover_path', 'UPDATE') as cover_write,
       has_column_privilege('authenticated', 'public.profiles', 'music_duration_s', 'SELECT') as duration_read,
       has_column_privilege('authenticated', 'public.profiles', 'music_duration_s', 'UPDATE') as duration_write;

select id, public from storage.buckets where id = 'avatars';

select policyname, cmd from pg_policies
 where schemaname = 'storage' and tablename = 'objects'
   and policyname in ('avatars_insert', 'avatars_read', 'avatars_delete')
 order by policyname;
