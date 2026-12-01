-- ============================================================
-- 聊天 App 后端结构 v3 追加（群聊）（Supabase / Postgres）
-- 用法：先跑完 schema.sql、schema-v2.sql，再在 SQL Editor 里
--       整段粘贴本文件，点 Run。
-- 可重复运行：重复跑不会报错，也不会动已有数据。
-- 内容：groups / group_members / group_keys / group_messages
--       四张表 + 全部 RLS 规则 + 实时推送登记
--       + chat-images 桶读策略扩展（群图片路径）。
-- 设计口径（与 App 设计卡 §10 一一对应）：
--   群消息端到端加密——一把群密钥由成员本地生成，服务器只存
--   「用每位成员公钥封装过的群密钥副本」和 secretbox 密文，
--   永远不见群密钥明文，也不见消息原文。
--   任意成员可邀请，owner 可踢人/改名/解散，owner 不能直退。
-- 修正记录：初版把 is_group_member 函数写在 group_members 建表
--   之前，SQL 语言函数建时即校验表存在，报 42P01。本版改为
--   先建两张表、再建函数、最后建全部策略，语句内容未动。
-- ============================================================

-- ---------- 1. 群（先只建表，策略在函数之后统一建） ----------
create table if not exists public.groups (
  id         uuid primary key,
  name       text not null default '群聊',
  owner_id   uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now()
);

alter table public.groups enable row level security;

-- ---------- 2. 群成员（先只建表） ----------
create table if not exists public.group_members (
  group_id  uuid not null references public.groups (id) on delete cascade,
  user_id   uuid not null references public.profiles (id) on delete cascade,
  role      text not null default 'member'
            check (role in ('owner', 'member')),
  joined_at timestamptz not null default now(),
  primary key (group_id, user_id)
);

create index if not exists group_members_user_idx
  on public.group_members (user_id);

alter table public.group_members enable row level security;

-- ---------- 3. 成员判定辅助函数（两张表都建好后才能建） ----------
-- 下面所有表的策略都要问「当前用户是不是这个群的成员」。直接在
-- 策略里查 group_members 会和它自己的策略互相递归，所以用一个
-- security definer 函数绕开行级规则只查这一件事。
create or replace function public.is_group_member(p_group_id uuid)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.group_members
     where group_id = p_group_id
       and user_id = auth.uid()
  );
$$;

-- ---------- 4. 群的策略 ----------
-- 群主和成员能看见这个群
drop policy if exists "groups_read" on public.groups;
create policy "groups_read" on public.groups
  for select to authenticated
  using (owner_id = auth.uid() or public.is_group_member(id));
-- 建群时群主只能是自己
drop policy if exists "groups_insert" on public.groups;
create policy "groups_insert" on public.groups
  for insert to authenticated
  with check (owner_id = auth.uid());
-- 改群名只有群主
drop policy if exists "groups_update" on public.groups;
create policy "groups_update" on public.groups
  for update to authenticated
  using (owner_id = auth.uid())
  with check (owner_id = auth.uid());
-- 解散只有群主（删群行会级联清成员/密钥/消息）
drop policy if exists "groups_delete" on public.groups;
create policy "groups_delete" on public.groups
  for delete to authenticated
  using (owner_id = auth.uid());

-- ---------- 5. 群成员的策略 ----------
-- 成员能看见本群的完整成员名单
drop policy if exists "group_members_read" on public.group_members;
create policy "group_members_read" on public.group_members
  for select to authenticated
  using (public.is_group_member(group_id));
-- 加人两条路：建群时群主写下自己和初始成员（此刻自己还不是成员行）；
-- 之后任意成员邀请新人
drop policy if exists "group_members_insert" on public.group_members;
create policy "group_members_insert" on public.group_members
  for insert to authenticated
  with check (
    exists (
      select 1 from public.groups g
       where g.id = group_id and g.owner_id = auth.uid()
    )
    or public.is_group_member(group_id)
  );
-- 删成员两条路：自己退群；群主踢人（群主踢不了自己——群主只能解散）
drop policy if exists "group_members_delete" on public.group_members;
create policy "group_members_delete" on public.group_members
  for delete to authenticated
  using (
    user_id = auth.uid()
    or (
      user_id <> auth.uid()
      and exists (
        select 1 from public.groups g
         where g.id = group_id and g.owner_id = auth.uid()
      )
    )
  );
-- v1 不改 role（不做群主转让），所以不给 update 策略。

-- ---------- 6. 群密钥的封装副本 ----------
-- 一把群密钥按版本存：每位成员一行，wrapped_key 是「用这位成员的
-- 公钥 crypto_box 封好的群密钥」，wrapped_by 记封装人（解封时要
-- 拿封装人的公钥开盒）。服务器存的永远只是封装后的副本。
create table if not exists public.group_keys (
  group_id    uuid not null references public.groups (id) on delete cascade,
  user_id     uuid not null references public.profiles (id) on delete cascade,
  key_version int  not null,
  wrapped_key text not null,
  wrapped_by  uuid not null references public.profiles (id) on delete cascade,
  created_at  timestamptz not null default now(),
  primary key (group_id, user_id, key_version)
);

create index if not exists group_keys_user_idx
  on public.group_keys (user_id, group_id);

alter table public.group_keys enable row level security;

-- 本群成员可读本群的密钥行：封装副本是收件人才开得了的密文，
-- 同群成员看见副本也拿不到群密钥；放开读是为了让任一成员能
-- 发现「谁还缺当前版本的副本」并替他补封装（自愈逻辑靠它）。
drop policy if exists "group_keys_read" on public.group_keys;
create policy "group_keys_read" on public.group_keys
  for select to authenticated
  using (public.is_group_member(group_id));
-- 写副本：必须是本群成员、封装人是自己、收件人也是本群成员
drop policy if exists "group_keys_insert" on public.group_keys;
create policy "group_keys_insert" on public.group_keys
  for insert to authenticated
  with check (
    wrapped_by = auth.uid()
    and public.is_group_member(group_id)
    and exists (
      select 1 from public.group_members gm
       where gm.group_id = group_keys.group_id
         and gm.user_id = group_keys.user_id
    )
  );
-- 删副本：删自己的（退群清理），或群主删（踢人后清掉被踢者的副本）
drop policy if exists "group_keys_delete" on public.group_keys;
create policy "group_keys_delete" on public.group_keys
  for delete to authenticated
  using (
    user_id = auth.uid()
    or exists (
      select 1 from public.groups g
       where g.id = group_id and g.owner_id = auth.uid()
    )
  );

-- ---------- 7. 群消息（只存密文） ----------
-- ciphertext 格式（版本化，App 侧定义）：
--   文字 gv1:<key_version>:<nonce>:<secretbox 密文>
--   图片 gimg1:<key_version>:<chat-images 桶内路径>
create table if not exists public.group_messages (
  id         uuid primary key,
  group_id   uuid not null references public.groups (id) on delete cascade,
  sender_id  uuid not null references public.profiles (id) on delete cascade,
  ciphertext text not null,
  msg_type   text not null default 'text'
             check (msg_type in ('text', 'image')),
  created_at timestamptz not null default now()
);

create index if not exists group_messages_group_idx
  on public.group_messages (group_id, created_at);

alter table public.group_messages enable row level security;

-- 成员能读本群消息
drop policy if exists "group_messages_read" on public.group_messages;
create policy "group_messages_read" on public.group_messages
  for select to authenticated
  using (public.is_group_member(group_id));
-- 只能以自己名义往自己在的群里发
drop policy if exists "group_messages_insert" on public.group_messages;
create policy "group_messages_insert" on public.group_messages
  for insert to authenticated
  with check (
    sender_id = auth.uid()
    and public.is_group_member(group_id)
  );
-- v1 不做撤回：不给 update/delete 策略（本地删除只删本机那份）。

-- 实时推送：新群消息即时推给在线成员；成员变动推给当事人
-- （被邀请进群的人靠它当场发现新群）。
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'group_messages'
  ) then
    alter publication supabase_realtime add table public.group_messages;
  end if;
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'group_members'
  ) then
    alter publication supabase_realtime add table public.group_members;
  end if;
end $$;

-- ---------- 8. chat-images 桶：群图片路径扩展 ----------
-- 群图片路径约定：<发送方uid>/group-<群id>/<文件名>，图用群密钥
-- secretbox 封好再传。原策略只认「第一段=我」或「第二段=收方uid」
-- （一对一），群成员下载别人发的群图会过不了，所以把读策略扩成
-- 三条任一成立即可。写策略本来就是「第一段=我」，群图上传天然
-- 覆盖，不用改；删策略维持「只能删自己传的」，群图同口径。
insert into storage.buckets (id, name, public)
values ('chat-images', 'chat-images', false)
on conflict (id) do nothing;

drop policy if exists "chat_images_read" on storage.objects;
create policy "chat_images_read" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'chat-images'
    and (
      (storage.foldername(name))[1] = auth.uid()::text
      or (storage.foldername(name))[2] = auth.uid()::text
      or (
        (storage.foldername(name))[2] like 'group-%'
        and exists (
          select 1 from public.group_members gm
           where gm.user_id = auth.uid()
             and gm.group_id::text =
                 substring((storage.foldername(name))[2] from 7)
        )
      )
    )
  );
