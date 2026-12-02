-- TuxunChat schema v15：v2.3.0 合成版後台（設計卡 §59）
--
-- 本文件冪等、可重複運行，只在 v1–v14 之上增量。內容：
-- §1 profiles 加列：gender／region（第 8 項）、moments_range
--    （第 7 項朋友圈可見時間範圍）、media_over_since（第 19
--    項配額越線時刻）。
-- §2 site_config 加媒體配額兩列（第 19 項）：media_warn_bytes
--    默認 80 MB、media_limit_bytes 默認 150 MB（個人上傳總量
--    口徑，站長可在後台改 site_config 這一行的值調節）。
-- §3 撤回改版（第 15 項）：messages／group_messages 加
--    recall_note 列；兩個守衛函數重寫——撤回不再限 2 分鐘
--    （其餘守衛逐字保留 v6），recall_note 只許在撤回同一次
--    更新里由發方寫入。
-- §4 閱後即焚（第 16 項）：messages／group_messages 加
--    burn_seconds 列；conv_burn 表（一對一當前時效）；
--    groups 加 burn_seconds／burn_updated_by；
--    burn_expire_message／burn_expire_group_message 兩個
--    RPC（任一方可調、到期才真刪）。
-- §5 雙向刪除（第 14 項）：conv_wipes 表＋wipe_conversation
--    RPC（刪雙方全部消息行＋chat-images 桶雙方互發文件）。
-- §6 狀態（第 13 項）：statuses／status_likes／
--    status_comments 三表＋RLS（照朋友圈先例：好友可讀
--    未到期、作者讀全部自己的）。
-- §7 臨時會話（第 17 項）：temp_convs 表＋messages.temp_id
--    列＋allow_save 守衛觸發器。
-- §8 定時清理（第 13/16/17/19 項共用）：cleanup_old_media
--    （7 天媒體）、cleanup_status_images（狀態圖 3 個月）、
--    cleanup_temp_convs（臨時會話 1 個月）、cleanup_burned
--    （閱後即焚到期行）；pg_cron 可用時掛每日任務，掛不上
--    不報錯（App 側有 API 兜底清理，見跑前須知）。
-- §9 朋友圈可見時間範圍下沉（第 7 項）：moments_read 等五
--    政策在 v14 全文之上加作者 range 門（pair_blocked 不動）。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。
-- 跑前須知：
-- 1) 本文件沒跑之前，App 全部照常（fail-soft）：新功能入口
--    點了出「還沒開通」類人話，舊功能零影響；跑通後自動
--    生效，不用再發版。
-- 2) §8 的清理函數會嘗試直接刪 storage.objects 行。若託管
--    平台攔截直刪，函數會報錯、cron 任務在日誌里失敗——
--    政策仍由 App 兜底執行（作者本人進 App 時用 Storage
--    API 刪自己已到期的文件），不會出現「以為刪了其實沒
--    刪」還不自知：App 兜底以 API 實際結果為準。
-- 3) pg_cron 若未啟用，§8 末尾的 DO 塊只發 notice 不中斷，
--    其餘章節照常生效。

-- ---------- §1 profiles 加列 ----------

alter table public.profiles
  add column if not exists gender text,
  add column if not exists region text,
  add column if not exists moments_range text not null default 'all',
  add column if not exists media_over_since timestamptz;

-- ---------- §2 site_config 配額列 ----------

alter table public.site_config
  add column if not exists media_warn_bytes bigint not null default 83886080,
  add column if not exists media_limit_bytes bigint not null default 157286400;

-- ---------- §3 撤回改版：recall_note＋守衛去窗口 ----------

alter table public.messages
  add column if not exists recall_note text;
alter table public.group_messages
  add column if not exists recall_note text;

-- 與 v6 同結構，兩處改動：①撤回分支去掉 2 分鐘窗口兩條；
-- ②recall_note 只許在 recalled_at 由空變戳的同一次更新里、
--    由發方一併寫入，其餘情形 recall_note 視為身份列不可變。
create or replace function public.guard_messages_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.id <> old.id
       or new.sender_id <> old.sender_id
       or new.recipient_id <> old.recipient_id
       or new.ciphertext <> old.ciphertext
       or new.msg_type <> old.msg_type
       or new.created_at <> old.created_at then
      raise exception 'message identity columns are immutable';
    end if;
    if new.recalled_at is distinct from old.recalled_at then
      if auth.uid() <> old.sender_id
         or old.recalled_at is not null
         or new.recalled_at is null then
        raise exception 'recall is only allowed by the sender';
      end if;
      if new.delivered_at is distinct from old.delivered_at
         or new.read_at is distinct from old.read_at then
        raise exception 'recall may not change receipts';
      end if;
    elsif new.recall_note is distinct from old.recall_note then
      raise exception 'recall note may only be set together with a recall';
    end if;
  end if;
  return new;
end;
$$;

create or replace function public.guard_group_messages_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.id <> old.id
       or new.group_id <> old.group_id
       or new.sender_id <> old.sender_id
       or new.ciphertext <> old.ciphertext
       or new.msg_type <> old.msg_type
       or new.created_at <> old.created_at then
      raise exception 'group message identity columns are immutable';
    end if;
    if new.recalled_at is distinct from old.recalled_at then
      if auth.uid() <> old.sender_id
         or old.recalled_at is not null
         or new.recalled_at is null then
        raise exception 'recall is only allowed by the sender';
      end if;
    elsif new.recall_note is distinct from old.recall_note then
      raise exception 'recall note may only be set together with a recall';
    end if;
  end if;
  return new;
end;
$$;

-- ---------- §4 閱後即焚 ----------

alter table public.messages
  add column if not exists burn_seconds int;
alter table public.group_messages
  add column if not exists burn_seconds int;
alter table public.groups
  add column if not exists burn_seconds int,
  add column if not exists burn_updated_by uuid references public.profiles (id) on delete set null;

create table if not exists public.conv_burn (
  low_id     uuid not null references public.profiles (id) on delete cascade,
  high_id    uuid not null references public.profiles (id) on delete cascade,
  seconds    int not null default 0,
  updated_by uuid references public.profiles (id) on delete set null,
  updated_at timestamptz not null default now(),
  primary key (low_id, high_id),
  check (low_id < high_id)
);

alter table public.conv_burn enable row level security;

drop policy if exists "conv_burn_read" on public.conv_burn;
create policy "conv_burn_read" on public.conv_burn
  for select to authenticated
  using (low_id = auth.uid() or high_id = auth.uid());

drop policy if exists "conv_burn_insert" on public.conv_burn;
create policy "conv_burn_insert" on public.conv_burn
  for insert to authenticated
  with check (low_id = auth.uid() or high_id = auth.uid());

drop policy if exists "conv_burn_update" on public.conv_burn;
create policy "conv_burn_update" on public.conv_burn
  for update to authenticated
  using (low_id = auth.uid() or high_id = auth.uid())
  with check (low_id = auth.uid() or high_id = auth.uid());

-- 一對一：以 read_at 起計，到期任一方可刪（definer 繞 RLS，
-- 函數內自查參與者與到期條件）。
create or replace function public.burn_expire_message(p_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v record;
begin
  select * into v from public.messages where id = p_id;
  if not found then return false; end if;
  if auth.uid() is not null
     and auth.uid() <> v.sender_id and auth.uid() <> v.recipient_id then
    return false;
  end if;
  if v.burn_seconds is null or v.read_at is null then return false; end if;
  if now() <= v.read_at + make_interval(secs => v.burn_seconds) then
    return false;
  end if;
  delete from public.messages where id = p_id;
  return true;
end;
$$;

revoke execute on function public.burn_expire_message(uuid) from public, anon;
grant execute on function public.burn_expire_message(uuid) to authenticated;

-- 群聊：無逐人 read_at，以 created_at 起計（近似口徑，設計
-- 卡 §59.16 注明：各端本地按各自已讀起計才是主保證，伺服器
-- 行只是密文殘留清理）。成員任一方可調。
-- Sets a group's burn timer (§59.16). The groups table's update
-- policy is owner-only (rename/mute live there), so members go
-- through this definer path, which checks membership itself and
-- touches only the two burn columns.
create or replace function public.set_group_burn(p_group uuid, p_seconds int)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if auth.uid() is null then
    raise exception 'not signed in';
  end if;
  if not exists (
    select 1 from public.group_members gm
    where gm.group_id = p_group and gm.user_id = auth.uid()
  ) then
    raise exception 'not a member';
  end if;
  if p_seconds is not null and (p_seconds < 0 or p_seconds > 2592000) then
    raise exception 'burn seconds out of range';
  end if;
  update public.groups
  set burn_seconds = nullif(p_seconds, 0),
      burn_updated_by = auth.uid()
  where id = p_group;
end;
$$;

create or replace function public.burn_expire_group_message(p_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v record;
begin
  select * into v from public.group_messages where id = p_id;
  if not found then return false; end if;
  if auth.uid() is not null and not exists (
    select 1 from public.group_members gm
     where gm.group_id = v.group_id and gm.user_id = auth.uid()
  ) then
    return false;
  end if;
  if v.burn_seconds is null then return false; end if;
  if now() <= v.created_at + make_interval(secs => v.burn_seconds) then
    return false;
  end if;
  delete from public.group_messages where id = p_id;
  return true;
end;
$$;

revoke execute on function public.burn_expire_group_message(uuid) from public, anon;
grant execute on function public.burn_expire_group_message(uuid) to authenticated;

-- ---------- §5 雙向刪除 ----------

create table if not exists public.conv_wipes (
  low_id   uuid not null references public.profiles (id) on delete cascade,
  high_id  uuid not null references public.profiles (id) on delete cascade,
  wiped_by uuid not null references public.profiles (id) on delete cascade,
  wiped_at timestamptz not null default now(),
  primary key (low_id, high_id),
  check (low_id < high_id)
);

alter table public.conv_wipes enable row level security;

drop policy if exists "conv_wipes_read" on public.conv_wipes;
create policy "conv_wipes_read" on public.conv_wipes
  for select to authenticated
  using (low_id = auth.uid() or high_id = auth.uid());
-- 不建寫政策：寫入只走 wipe_conversation（definer）。
revoke insert, update, delete on public.conv_wipes from anon, authenticated;

create or replace function public.wipe_conversation(p_peer uuid)
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
  v_count int;
begin
  if v_me is null or p_peer is null or p_peer = v_me then
    raise exception 'invalid wipe target';
  end if;
  v_low := least(v_me, p_peer);
  v_high := greatest(v_me, p_peer);

  delete from public.messages
   where (sender_id = v_me and recipient_id = p_peer)
      or (sender_id = p_peer and recipient_id = v_me);
  get diagnostics v_count = row_count;

  -- chat-images 桶：路徑 <上傳者>/<對方>/…，兩向都刪。
  delete from storage.objects
   where bucket_id = 'chat-images'
     and ((split_part(name, '/', 1) = v_me::text
           and split_part(name, '/', 2) = p_peer::text)
       or (split_part(name, '/', 1) = p_peer::text
           and split_part(name, '/', 2) = v_me::text));

  delete from public.conv_burn
   where low_id = v_low and high_id = v_high;

  insert into public.conv_wipes (low_id, high_id, wiped_by, wiped_at)
  values (v_low, v_high, v_me, now())
  on conflict (low_id, high_id) do update
    set wiped_by = excluded.wiped_by,
        wiped_at = excluded.wiped_at;

  return v_count;
end;
$$;

revoke execute on function public.wipe_conversation(uuid) from public, anon;
grant execute on function public.wipe_conversation(uuid) to authenticated;

-- ---------- §6 狀態 ----------

create table if not exists public.statuses (
  id         uuid primary key default gen_random_uuid(),
  author_id  uuid not null references public.profiles (id) on delete cascade,
  emoji      text not null default '',
  body       text not null default '',
  image_path text,
  spoiler    boolean not null default false,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null
);

create index if not exists statuses_author_idx
  on public.statuses (author_id, expires_at desc);

create table if not exists public.status_likes (
  status_id  uuid not null references public.statuses (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (status_id, user_id)
);

create table if not exists public.status_comments (
  id         uuid primary key default gen_random_uuid(),
  status_id  uuid not null references public.statuses (id) on delete cascade,
  author_id  uuid not null references public.profiles (id) on delete cascade,
  body       text not null,
  created_at timestamptz not null default now()
);

create index if not exists status_comments_status_idx
  on public.status_comments (status_id, created_at);

alter table public.statuses enable row level security;
alter table public.status_likes enable row level security;
alter table public.status_comments enable row level security;

-- 可見性判定（與 moments 先例同形）：作者本人恒可見（含已
-- 到期，給作者自己的歷史面）；好友只可見未到期的。
create or replace function public.status_visible_to(
  p_status uuid,
  p_viewer uuid
)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.statuses s
     where s.id = p_status
       and (
         s.author_id = p_viewer
         or (
           s.expires_at > now()
           and exists (
             select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = p_viewer and f.addressee_id = s.author_id)
                  or (f.addressee_id = p_viewer and f.requester_id = s.author_id))
           )
         )
       )
  );
$$;

revoke execute on function public.status_visible_to(uuid, uuid) from public, anon;
grant execute on function public.status_visible_to(uuid, uuid) to authenticated;

drop policy if exists "statuses_read" on public.statuses;
create policy "statuses_read" on public.statuses
  for select to authenticated
  using (public.status_visible_to(id, auth.uid()));

drop policy if exists "statuses_insert" on public.statuses;
create policy "statuses_insert" on public.statuses
  for insert to authenticated
  with check (author_id = auth.uid());

drop policy if exists "statuses_update" on public.statuses;
create policy "statuses_update" on public.statuses
  for update to authenticated
  using (author_id = auth.uid())
  with check (author_id = auth.uid());

drop policy if exists "statuses_delete" on public.statuses;
create policy "statuses_delete" on public.statuses
  for delete to authenticated
  using (author_id = auth.uid());

drop policy if exists "status_likes_read" on public.status_likes;
create policy "status_likes_read" on public.status_likes
  for select to authenticated
  using (public.status_visible_to(status_id, auth.uid()));

drop policy if exists "status_likes_insert" on public.status_likes;
create policy "status_likes_insert" on public.status_likes
  for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (
      select 1 from public.statuses s
       where s.id = status_id and s.expires_at > now()
         and public.status_visible_to(s.id, auth.uid())
    )
  );

drop policy if exists "status_likes_delete" on public.status_likes;
create policy "status_likes_delete" on public.status_likes
  for delete to authenticated
  using (user_id = auth.uid());

drop policy if exists "status_comments_read" on public.status_comments;
create policy "status_comments_read" on public.status_comments
  for select to authenticated
  using (public.status_visible_to(status_id, auth.uid()));

drop policy if exists "status_comments_insert" on public.status_comments;
create policy "status_comments_insert" on public.status_comments
  for insert to authenticated
  with check (
    author_id = auth.uid()
    and exists (
      select 1 from public.statuses s
       where s.id = status_id and s.expires_at > now()
         and public.status_visible_to(s.id, auth.uid())
    )
  );

drop policy if exists "status_comments_delete" on public.status_comments;
create policy "status_comments_delete" on public.status_comments
  for delete to authenticated
  using (author_id = auth.uid());

-- ---------- §7 臨時會話 ----------

create table if not exists public.temp_convs (
  id            uuid primary key default gen_random_uuid(),
  user_a        uuid not null references public.profiles (id) on delete cascade,
  user_b        uuid not null references public.profiles (id) on delete cascade,
  created_at    timestamptz not null default now(),
  expires_at    timestamptz not null,
  allow_save_a  boolean not null default false,
  allow_save_b  boolean not null default false,
  check (user_a <> user_b)
);

create index if not exists temp_convs_users_idx
  on public.temp_convs (user_a, user_b, expires_at desc);

alter table public.messages
  add column if not exists temp_id uuid references public.temp_convs (id) on delete cascade;

alter table public.temp_convs enable row level security;

drop policy if exists "temp_convs_read" on public.temp_convs;
create policy "temp_convs_read" on public.temp_convs
  for select to authenticated
  using (user_a = auth.uid() or user_b = auth.uid());

drop policy if exists "temp_convs_insert" on public.temp_convs;
create policy "temp_convs_insert" on public.temp_convs
  for insert to authenticated
  with check (
    (user_a = auth.uid() or user_b = auth.uid())
    and exists (
      select 1 from public.friendships f
       where f.status = 'accepted'
         and ((f.requester_id = user_a and f.addressee_id = user_b)
           or (f.addressee_id = user_a and f.requester_id = user_b))
    )
  );

drop policy if exists "temp_convs_update" on public.temp_convs;
create policy "temp_convs_update" on public.temp_convs
  for update to authenticated
  using (user_a = auth.uid() or user_b = auth.uid())
  with check (user_a = auth.uid() or user_b = auth.uid());

-- allow_save 只許本人改自己那欄，其餘列不可變。
create or replace function public.guard_temp_convs_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.id <> old.id or new.user_a <> old.user_a
       or new.user_b <> old.user_b
       or new.created_at <> old.created_at
       or new.expires_at <> old.expires_at then
      raise exception 'temp conversation identity columns are immutable';
    end if;
    if new.allow_save_a is distinct from old.allow_save_a
       and auth.uid() <> old.user_a then
      raise exception 'only user_a may change allow_save_a';
    end if;
    if new.allow_save_b is distinct from old.allow_save_b
       and auth.uid() <> old.user_b then
      raise exception 'only user_b may change allow_save_b';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists temp_convs_update_guard on public.temp_convs;
create trigger temp_convs_update_guard
  before update on public.temp_convs
  for each row execute function public.guard_temp_convs_update();

-- ---------- §8 定時清理 ----------

-- 7 天媒體：chat-images 全桶；moments 桶只刪動態媒體（排除
-- 頭像 avatar-*、封面 cover.jpg、狀態圖 status/ 子目錄——
-- 狀態圖走 §8 的 3 個月規矩）。
create or replace function public.cleanup_old_media()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count int := 0;
  v_n int;
begin
  delete from storage.objects
   where bucket_id = 'chat-images'
     and created_at < now() - interval '7 days';
  get diagnostics v_n = row_count;
  v_count := v_count + v_n;

  delete from storage.objects
   where bucket_id = 'moments'
     and created_at < now() - interval '7 days'
     and split_part(name, '/', 2) not like 'avatar-%'
     and split_part(name, '/', 2) <> 'cover.jpg'
     and split_part(name, '/', 2) <> 'status';
  get diagnostics v_n = row_count;
  v_count := v_count + v_n;

  return v_count;
end;
$$;

-- 狀態圖 3 個月：刪文件＋把 statuses.image_path 置空（文字
-- 永久保留，行不刪）。
create or replace function public.cleanup_status_images()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count int := 0;
  r record;
begin
  for r in
    select id, image_path from public.statuses
     where image_path is not null
       and created_at < now() - interval '3 months'
  loop
    delete from storage.objects
     where bucket_id = 'moments' and name = r.image_path;
    update public.statuses set image_path = null where id = r.id;
    v_count := v_count + 1;
  end loop;
  return v_count;
end;
$$;

-- 臨時會話到期：先刪其消息，再刪會話行。
create or replace function public.cleanup_temp_convs()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count int;
begin
  delete from public.messages
   where temp_id in (
     select id from public.temp_convs where expires_at < now()
   );
  delete from public.temp_convs where expires_at < now();
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

-- 閱後即焚到期行（與 burn_expire_* 同判據的批量版）。
create or replace function public.cleanup_burned()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count int := 0;
  v_n int;
begin
  delete from public.messages
   where burn_seconds is not null
     and read_at is not null
     and now() > read_at + make_interval(secs => burn_seconds);
  get diagnostics v_n = row_count;
  v_count := v_count + v_n;

  delete from public.group_messages
   where burn_seconds is not null
     and now() > created_at + make_interval(secs => burn_seconds);
  get diagnostics v_n = row_count;
  v_count := v_count + v_n;

  return v_count;
end;
$$;

revoke execute on function public.cleanup_old_media() from public, anon, authenticated;
revoke execute on function public.cleanup_status_images() from public, anon, authenticated;
revoke execute on function public.cleanup_temp_convs() from public, anon, authenticated;
revoke execute on function public.cleanup_burned() from public, anon, authenticated;

-- pg_cron 掛任務（擴展不可用時只 notice，不中斷本文件）。
do $$
begin
  create extension if not exists pg_cron;
  perform cron.unschedule(jobid) from cron.job
   where jobname in ('tc-cleanup-daily', 'tc-cleanup-status');
  perform cron.schedule(
    'tc-cleanup-daily', '17 3 * * *',
    'select public.cleanup_old_media(); select public.cleanup_temp_convs(); select public.cleanup_burned();'
  );
  perform cron.schedule(
    'tc-cleanup-status', '47 3 * * *',
    'select public.cleanup_status_images();'
  );
exception when others then
  raise notice 'pg_cron unavailable, scheduled cleanup not installed: %', sqlerrm;
end;
$$;

-- ---------- §9 朋友圈可見時間範圍下沉 ----------

-- 作者的 range 間隔（'all' 或未知值回 null＝不限）。
create or replace function public.moments_range_cutoff(p_author uuid)
returns timestamptz
language sql
security definer
set search_path = public
stable
as $$
  select case coalesce(
           (select moments_range from public.profiles where id = p_author),
           'all')
    when '3d' then now() - interval '3 days'
    when '1m' then now() - interval '1 month'
    when '6m' then now() - interval '6 months'
    else null
  end;
$$;

revoke execute on function public.moments_range_cutoff(uuid) from public, anon;
grant execute on function public.moments_range_cutoff(uuid) to authenticated;

-- moments_read：v14 全文＋非作者觀看加 range 門（作者本人、
-- pair_blocked 口徑不動；remind 同受 range 門，與 §34 的
-- 「提醒不過權限門」一致）。
drop policy if exists "moments_read" on public.moments;
create policy "moments_read" on public.moments
  for select to authenticated
  using (
    author_id = auth.uid()
    or (
      not public.moments_pair_blocked(auth.uid(), author_id)
      and (
        public.moments_range_cutoff(author_id) is null
        or created_at > public.moments_range_cutoff(author_id)
      )
      and (
        auth.uid() = any(remind_user_ids)
        or (
          visibility = 'public'
          and exists (
            select 1 from public.friendships f
            where f.status = 'accepted'
              and ((f.requester_id = auth.uid() and f.addressee_id = author_id)
                or (f.addressee_id = auth.uid() and f.requester_id = author_id))
          )
        )
      )
    )
  );

-- likes/comments 四政策：v14 全文＋父動態 range 門。
drop policy if exists "moment_likes_read" on public.moment_likes;
create policy "moment_likes_read" on public.moment_likes
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and (public.moments_range_cutoff(m.author_id) is null
                 or m.created_at > public.moments_range_cutoff(m.author_id))
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

drop policy if exists "moment_comments_read" on public.moment_comments;
create policy "moment_comments_read" on public.moment_comments
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and (public.moments_range_cutoff(m.author_id) is null
                 or m.created_at > public.moments_range_cutoff(m.author_id))
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

drop policy if exists "moment_likes_insert" on public.moment_likes;
create policy "moment_likes_insert" on public.moment_likes
  for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and (public.moments_range_cutoff(m.author_id) is null
                 or m.created_at > public.moments_range_cutoff(m.author_id))
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

drop policy if exists "moment_comments_insert" on public.moment_comments;
create policy "moment_comments_insert" on public.moment_comments
  for insert to authenticated
  with check (
    author_id = auth.uid()
    and exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and (public.moments_range_cutoff(m.author_id) is null
                 or m.created_at > public.moments_range_cutoff(m.author_id))
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

-- ---------- 驗證查詢（跑完對一眼） ----------
-- 1) 新列在位：應回 9 行。
-- select table_name, column_name from information_schema.columns
--  where table_schema = 'public'
--    and ((table_name = 'profiles' and column_name in
--          ('gender', 'region', 'moments_range', 'media_over_since'))
--      or (table_name = 'site_config' and column_name in
--          ('media_warn_bytes', 'media_limit_bytes'))
--      or (table_name in ('messages', 'group_messages') and column_name in
--          ('recall_note', 'burn_seconds'))
--      or (table_name = 'messages' and column_name = 'temp_id')
--      or (table_name = 'groups' and column_name in
--          ('burn_seconds', 'burn_updated_by')))
--  order by table_name, column_name;
-- 2) 新表在位：應回 5 行。
-- select table_name from information_schema.tables
--  where table_schema = 'public'
--    and table_name in ('conv_burn', 'conv_wipes', 'statuses',
--                       'status_likes', 'status_comments', 'temp_convs')
--  order by table_name;
-- 3) 新函數在位：應回 9 行。
-- select proname from pg_proc
--  where pronamespace = 'public'::regnamespace
--    and proname in ('burn_expire_message', 'burn_expire_group_message',
--                    'wipe_conversation', 'status_visible_to',
--                    'guard_temp_convs_update', 'cleanup_old_media',
--                    'cleanup_status_images', 'cleanup_temp_convs',
--                    'cleanup_burned', 'moments_range_cutoff')
--  order by proname;
-- 4) cron 任務（pg_cron 可用時）：應回 2 行。
-- select jobname from cron.job
--  where jobname in ('tc-cleanup-daily', 'tc-cleanup-status');

-- §59.18 addendum: whole-body spoiler flag for moments (statuses
-- carries its own column in its create above).
alter table public.moments
  add column if not exists spoiler boolean not null default false;

-- ---------- §10 短視頻（第 22 項）：只存連結與元數據 ----------

create table if not exists public.shared_videos (
  id         uuid primary key default gen_random_uuid(),
  author_id  uuid not null references public.profiles (id) on delete cascade,
  platform   text not null default 'youtube',
  video_id   text not null,
  source_url text not null,
  title      text not null default '',
  thumb_url  text not null default '',
  created_at timestamptz not null default now()
);

create index if not exists shared_videos_created_idx
  on public.shared_videos (created_at desc);

alter table public.shared_videos enable row level security;

-- Readable by the author and accepted friends (moments precedent).
drop policy if exists "shared_videos_read" on public.shared_videos;
create policy "shared_videos_read" on public.shared_videos
  for select to authenticated
  using (
    author_id = auth.uid()
    or exists (
      select 1 from public.friendships f
       where f.status = 'accepted'
         and ((f.requester_id = auth.uid() and f.addressee_id = author_id)
           or (f.addressee_id = auth.uid() and f.requester_id = author_id))
    )
  );

drop policy if exists "shared_videos_insert" on public.shared_videos;
create policy "shared_videos_insert" on public.shared_videos
  for insert to authenticated
  with check (author_id = auth.uid());

drop policy if exists "shared_videos_delete" on public.shared_videos;
create policy "shared_videos_delete" on public.shared_videos
  for delete to authenticated
  using (author_id = auth.uid());
