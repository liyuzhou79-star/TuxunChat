-- ============================================================
-- 聊天 App 后端结构 v1.1（可重复运行版）（Supabase / Postgres）
-- 用法：在 Supabase 后台 SQL Editor 里整段粘贴，点 Run，一次跑完。
-- 内容：用户资料、好友关系、消息、邀请码四张表 + 全部 RLS 规则
--       + 实时推送登记 + 图片存储桶。
-- 设计口径：消息正文只存密文（端到端加密在 App 里做，服务器看不到原文）。
-- ============================================================

-- ---------- 1. 用户资料 ----------
create table if not exists public.profiles (
  id          uuid primary key references auth.users (id) on delete cascade,
  username    text not null unique,
  display_name text not null default '',
  avatar_path text,
  public_key  text not null default '',   -- 端到端加密的身份公钥（Base64），加好友时交换
  activated   boolean not null default false, -- 是否已用邀请码激活（开放注册模式下 App 注册即激活）
  created_at  timestamptz not null default now()
);

alter table public.profiles enable row level security;

-- 所有登录用户可读资料（搜人加好友、取对方公钥要用）
drop policy if exists "profiles_read" on public.profiles;
create policy "profiles_read" on public.profiles
  for select to authenticated using (true);
-- 只能建自己的资料行
drop policy if exists "profiles_insert_own" on public.profiles;
create policy "profiles_insert_own" on public.profiles
  for insert to authenticated with check (id = auth.uid());
-- 只能改自己的资料
drop policy if exists "profiles_update_own" on public.profiles;
create policy "profiles_update_own" on public.profiles
  for update to authenticated using (id = auth.uid()) with check (id = auth.uid());

-- ---------- 2. 好友关系 ----------
create table if not exists public.friendships (
  requester_id uuid not null references public.profiles (id) on delete cascade,
  addressee_id uuid not null references public.profiles (id) on delete cascade,
  status       text not null default 'pending'
               check (status in ('pending', 'accepted', 'blocked')),
  created_at   timestamptz not null default now(),
  primary key (requester_id, addressee_id),
  check (requester_id <> addressee_id)
);

alter table public.friendships enable row level security;

-- 只看得见与自己有关的关系
drop policy if exists "friendships_read" on public.friendships;
create policy "friendships_read" on public.friendships
  for select to authenticated
  using (requester_id = auth.uid() or addressee_id = auth.uid());
-- 只能以自己名义发申请
drop policy if exists "friendships_insert" on public.friendships;
create policy "friendships_insert" on public.friendships
  for insert to authenticated with check (requester_id = auth.uid());
-- 被申请方可以接受/拉黑，申请方可以撤回（改状态）
drop policy if exists "friendships_update" on public.friendships;
create policy "friendships_update" on public.friendships
  for update to authenticated
  using (requester_id = auth.uid() or addressee_id = auth.uid())
  with check (requester_id = auth.uid() or addressee_id = auth.uid());
-- 双方都能删（删好友/拒申请）
drop policy if exists "friendships_delete" on public.friendships;
create policy "friendships_delete" on public.friendships
  for delete to authenticated
  using (requester_id = auth.uid() or addressee_id = auth.uid());

-- ---------- 3. 消息（只存密文） ----------
create table if not exists public.messages (
  id           uuid primary key default gen_random_uuid(),
  sender_id    uuid not null references public.profiles (id) on delete cascade,
  recipient_id uuid not null references public.profiles (id) on delete cascade,
  ciphertext   text not null,            -- 密文（Base64），服务器永远不见原文
  msg_type     text not null default 'text' check (msg_type in ('text', 'image')),
  created_at   timestamptz not null default now(),
  delivered_at timestamptz,
  read_at      timestamptz,
  check (sender_id <> recipient_id)
);

create index if not exists messages_inbox_idx
  on public.messages (recipient_id, created_at);
create index if not exists messages_pair_idx
  on public.messages (sender_id, recipient_id, created_at);

alter table public.messages enable row level security;

-- 收发双方能读这条消息
drop policy if exists "messages_read" on public.messages;
create policy "messages_read" on public.messages
  for select to authenticated
  using (sender_id = auth.uid() or recipient_id = auth.uid());
-- 只能以自己名义发，且对方必须是已接受的好友
drop policy if exists "messages_insert" on public.messages;
create policy "messages_insert" on public.messages
  for insert to authenticated
  with check (
    sender_id = auth.uid()
    and exists (
      select 1 from public.friendships f
      where f.status = 'accepted'
        and ((f.requester_id = auth.uid() and f.addressee_id = recipient_id)
          or (f.addressee_id = auth.uid() and f.requester_id = recipient_id))
    )
  );
-- 收方可以回填送达/已读时间（只许改这两个字段由 App 自觉，行级先限定必须是收方）
drop policy if exists "messages_update_receipt" on public.messages;
create policy "messages_update_receipt" on public.messages
  for update to authenticated
  using (recipient_id = auth.uid())
  with check (recipient_id = auth.uid());

-- 实时推送：新消息即时推给在线的收方
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'messages'
  ) then
    alter publication supabase_realtime add table public.messages;
  end if;
end $$;

-- ---------- 4. 邀请码 ----------
create table if not exists public.invite_codes (
  code       text primary key,
  note       text not null default '',
  created_by uuid references public.profiles (id) on delete set null,
  used_by    uuid references public.profiles (id) on delete set null,
  created_at timestamptz not null default now(),
  used_at    timestamptz
);

alter table public.invite_codes enable row level security;
-- 不给任何直接读写权限：只能通过下面的函数核销，防枚举。

create or replace function public.redeem_invite_code(p_code text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_used_by uuid;
begin
  select used_by into v_used_by
    from public.invite_codes
   where code = p_code
   for update;
  if not found or v_used_by is not null then
    return false;
  end if;
  update public.invite_codes
     set used_by = auth.uid(), used_at = now()
   where code = p_code;
  update public.profiles
     set activated = true
   where id = auth.uid();
  return true;
end;
$$;

-- ---------- 5. 图片存储桶（私有） ----------
-- 路径约定：<发送方uid>/<接收方uid>/<文件名>，图本身也是加密后上传。
insert into storage.buckets (id, name, public)
values ('chat-images', 'chat-images', false)
on conflict (id) do nothing;

drop policy if exists "chat_images_insert" on storage.objects;

create policy "chat_images_insert" on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'chat-images'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "chat_images_read" on storage.objects;

create policy "chat_images_read" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'chat-images'
    and ((storage.foldername(name))[1] = auth.uid()::text
      or (storage.foldername(name))[2] = auth.uid()::text)
  );

drop policy if exists "chat_images_delete" on storage.objects;

create policy "chat_images_delete" on storage.objects
  for delete to authenticated
  using (
    bucket_id = 'chat-images'
    and (storage.foldername(name))[1] = auth.uid()::text
  );
