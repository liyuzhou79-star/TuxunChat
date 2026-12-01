-- ============================================================
-- 聊天 App 后端结构 v6：v2.0.0 功能配套（Supabase / Postgres）
-- 用法：先跑完 schema.sql、schema-v2.sql、schema-v3.sql、
--       schema-v4-grants.sql、schema-v5-policies.sql，再在
--       SQL Editor 里整段粘贴本文件，点 Run。只需跑这一份。
-- 可重复运行：加栏都是 if not exists、策略都是先 drop 再建、
--       约束删除按定义查找，重复跑不会报错、不动业务数据。
-- 内容（对应设计卡 §17.6）：
--   1. 消息撤回：messages / group_messages 加 recalled_at，
--      发方在发出 2 分钟内可给自己的消息打撤回戳；v5 的
--      messages 守卫升级为「回执 + 撤回」双放行版。
--   2. 自聊会话：messages 放行自己给自己发消息（删
--      sender<>recipient 检查、insert 策略加自发分支）。
--   3. 朋友圈可见范围：moments 加 visibility 栏，private
--      动态只有作者能读（赞/评论的可见性跟随所属动态）。
--   4. 群公告：groups 加 announcement / announcement_at
--      （更新走既有群主 update 策略，无需新策略）。
--   5. 群内昵称：group_members 加 nickname 栏 + 本人行
--      update 策略 + 守卫（只许改 nickname 一栏）。
--   6. TChatID（§17.8）：profiles 加 tchat_id 栏（默认回填
--      =username）+ lower() 唯一索引 + 格式约束（NOT VALID，
--      只管新写入）+ 列级授权 + 「只能改一次」守卫触发器。
--   7. 站长工具（§18.4/18.5/18.6）：app_admins 表（种子按
--      username='Tuxun' 插入，跑之前请先核对这个用户名就是
--      站长账号）+ SECURITY DEFINER 函数：邀请码生成/列表/
--      作废、存储用量估算、注销账号。全部函数内验管理员
--      身份，普通用户直接调 RPC 也调不动。
--   8. 群管理（§18.7）：role 扩到 owner/admin/member、
--      group_members 加 muted_until、groups 加 all_muted；
--      管理写操作走 SECURITY DEFINER RPC（函数内验权限，
--      用 tuxun.admin_op 标志放行第 5 节的成员行守卫）；
--      group_messages 插入策略重建（禁言/全体禁言落到
--      服务器，绕过 App 也发不了）。
--   9. 朋友圈补齐（§18.8）：moments 加 video_path /
--      video_duration_sec / remind_user_ids；读策略放行
--      被提醒者读被提醒的那条动态。
--  10. 云备份桶（§18.15）：backups 私有桶，只能读写自己
--      文件夹里的文件。
-- ============================================================

-- ---------- 1a. messages 加撤回栏 ----------
alter table public.messages
  add column if not exists recalled_at timestamptz;

-- ---------- 1b. messages 守卫升级（回执 + 撤回） ----------
-- 替换 v5 的 guard_messages_update：API 上下文里更新消息行时，
-- 除以下两种情形外，所有列必须与旧值一致：
--   * 收方回填 delivered_at / read_at（v5 原口径）；
--   * 发方撤回：recalled_at 从空变为打戳，且打戳时间与当前
--     时间都必须落在 created_at 起 2 分钟窗口内。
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
         or new.recalled_at is null
         or new.recalled_at > old.created_at + interval '2 minutes'
         or now() > old.created_at + interval '2 minutes' then
        raise exception 'recall is only allowed by the sender within 2 minutes';
      end if;
      -- 撤回时不许顺带改回执
      if new.delivered_at is distinct from old.delivered_at
         or new.read_at is distinct from old.read_at then
        raise exception 'recall may not change receipts';
      end if;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists messages_update_guard on public.messages;
create trigger messages_update_guard
  before update on public.messages
  for each row execute function public.guard_messages_update();

-- 发方更新策略（撤回用）：行级只限「自己的行」，列级由上面的
-- 守卫管。收方的回执策略 messages_update_receipt 不动。
drop policy if exists "messages_update_recall" on public.messages;
create policy "messages_update_recall" on public.messages
  for update to authenticated
  using (sender_id = auth.uid())
  with check (sender_id = auth.uid());

-- ---------- 1c. group_messages 加撤回栏 + 守卫 + 策略 ----------
alter table public.group_messages
  add column if not exists recalled_at timestamptz;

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
         or new.recalled_at is null
         or new.recalled_at > old.created_at + interval '2 minutes'
         or now() > old.created_at + interval '2 minutes' then
        raise exception 'recall is only allowed by the sender within 2 minutes';
      end if;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists group_messages_update_guard on public.group_messages;
create trigger group_messages_update_guard
  before update on public.group_messages
  for each row execute function public.guard_group_messages_update();

drop policy if exists "group_messages_update_recall" on public.group_messages;
create policy "group_messages_update_recall" on public.group_messages
  for update to authenticated
  using (sender_id = auth.uid())
  with check (sender_id = auth.uid());

grant update on public.group_messages to authenticated;

-- ---------- 2. 自聊：放行自己给自己发消息 ----------
-- 删掉 sender_id <> recipient_id 的检查约束（按定义动态查找，
-- 不依赖自动生成的约束名）。
do $$
declare
  v_name text;
begin
  select conname into v_name
    from pg_constraint
   where conrelid = 'public.messages'::regclass
     and contype = 'c'
     and pg_get_constraintdef(oid) like '%sender_id <> recipient_id%';
  if v_name is not null then
    execute format('alter table public.messages drop constraint %I', v_name);
  end if;
end $$;

-- insert 策略重建：自发自收直接放行，其余仍要求已接受好友。
drop policy if exists "messages_insert" on public.messages;
create policy "messages_insert" on public.messages
  for insert to authenticated
  with check (
    sender_id = auth.uid()
    and (
      recipient_id = auth.uid()
      or exists (
        select 1 from public.friendships f
        where f.status = 'accepted'
          and ((f.requester_id = auth.uid() and f.addressee_id = recipient_id)
            or (f.addressee_id = auth.uid() and f.requester_id = recipient_id))
      )
    )
  );

-- ---------- 3. 朋友圈可见范围 ----------
alter table public.moments
  add column if not exists visibility text not null default 'public';

do $$
begin
  if not exists (
    select 1 from pg_constraint
     where conrelid = 'public.moments'::regclass
       and conname = 'moments_visibility_check'
  ) then
    alter table public.moments
      add constraint moments_visibility_check
      check (visibility in ('public', 'private'));
  end if;
end $$;

-- 可见性口径：作者永远可见；他人只有在动态为 public 且与
-- 作者是已接受好友时可见。赞与评论的可见性跟随所属动态。
drop policy if exists "moments_read" on public.moments;
create policy "moments_read" on public.moments
  for select to authenticated
  using (
    author_id = auth.uid()
    or (
      visibility = 'public'
      and exists (
        select 1 from public.friendships f
        where f.status = 'accepted'
          and ((f.requester_id = auth.uid() and f.addressee_id = author_id)
            or (f.addressee_id = auth.uid() and f.requester_id = author_id))
      )
    )
  );

drop policy if exists "moment_likes_read" on public.moment_likes;
create policy "moment_likes_read" on public.moment_likes
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            m.visibility = 'public'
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
            m.visibility = 'public'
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
            m.visibility = 'public'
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
            m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

-- ---------- 4. 群公告 ----------
alter table public.groups
  add column if not exists announcement text not null default '';
alter table public.groups
  add column if not exists announcement_at timestamptz;
-- 更新走既有 groups_update 策略（仅群主），列级授权补上新栏。
grant update (announcement, announcement_at) on public.groups to authenticated;

-- ---------- 5. 群内昵称 ----------
alter table public.group_members
  add column if not exists nickname text not null default '';

create or replace function public.guard_group_members_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.group_id <> old.group_id
       or new.user_id <> old.user_id
       or new.role <> old.role
       or new.joined_at is distinct from old.joined_at then
      raise exception 'only nickname may change on a group member row';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists group_members_update_guard on public.group_members;
create trigger group_members_update_guard
  before update on public.group_members
  for each row execute function public.guard_group_members_update();

drop policy if exists "group_members_update_own" on public.group_members;
create policy "group_members_update_own" on public.group_members
  for update to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

grant update (nickname) on public.group_members to authenticated;

-- ---------- 6. TChatID（§17.8） ----------
alter table public.profiles
  add column if not exists tchat_id text;

-- 存量回填：默认 = 用户名（用户名本身唯一，lower 唯一也不会撞；
-- 万一撞了，下面的唯一索引会当场报错，不会悄悄写坏）。
update public.profiles
   set tchat_id = username
 where tchat_id is null;

create unique index if not exists profiles_tchat_id_lower_idx
  on public.profiles (lower(tchat_id));

-- 格式：字母开头、6-20 位、字母/数字/下划线/短横线。
-- NOT VALID：存量用户名可以数字开头或短于 6 位（历史事实），
-- 约束只对之后的新写入生效，不回头卡存量行。
do $$
begin
  if not exists (
    select 1 from pg_constraint
     where conrelid = 'public.profiles'::regclass
       and conname = 'profiles_tchat_id_format'
  ) then
    alter table public.profiles
      add constraint profiles_tchat_id_format
      check (tchat_id ~ '^[A-Za-z][A-Za-z0-9_-]{5,19}$') not valid;
  end if;
end $$;

-- 列级授权：在 v5 的基础上只多放 tchat_id 一栏，其余不动。
grant update (tchat_id) on public.profiles to authenticated;

-- 「只能改一次」守卫：tchat_id 发生变化时，只许它原来还是
-- 默认值（为空或等于用户名）；改过一次后 old≠username，
-- 再改直接拒绝。其他栏位的变化不归这个守卫管（仍走 v5
-- 的列级授权）。
create or replace function public.guard_profiles_tchat_id()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null
     and new.tchat_id is distinct from old.tchat_id then
    if old.tchat_id is not null and old.tchat_id <> old.username then
      raise exception 'tchat_id can only be changed once';
    end if;
    if new.tchat_id is null
       or new.tchat_id !~ '^[A-Za-z][A-Za-z0-9_-]{5,19}$' then
      raise exception 'tchat_id format invalid';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists profiles_tchat_id_guard on public.profiles;
create trigger profiles_tchat_id_guard
  before update on public.profiles
  for each row execute function public.guard_profiles_tchat_id();

-- ---------- 7. 站长工具：app_admins + 函数群（§18.4/18.5/18.6） ----------
create table if not exists public.app_admins (
  user_id    uuid primary key references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now()
);

alter table public.app_admins enable row level security;
-- 不建任何策略：普通用户连读都读不到这张表；下面的函数是
-- SECURITY DEFINER，绕开行级规则但在函数体内先验身份。

-- 种子：把站长账号放进去（按用户名查 id；跑之前请核对
-- 'Tuxun' 就是站长在 TuxunChat 的用户名，不是就改掉这行）。
insert into public.app_admins (user_id)
select id from public.profiles where username = 'Tuxun'
on conflict (user_id) do nothing;

create or replace function public.is_app_admin(p_uid uuid)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (select 1 from public.app_admins where user_id = p_uid);
$$;

-- 当前调用者是不是站长（App 用它决定要不要显示站长工具入口）。
create or replace function public.admin_am_i()
returns boolean
language plpgsql
security definer
set search_path = public
as $$
begin
  return public.is_app_admin(auth.uid());
end;
$$;

-- 生成邀请码：一次 1-50 个，返回生成的码。格式 TC-XXXXXX
-- （字符集去掉易混字符），与已有码撞了就重掷。
create or replace function public.admin_create_invite_codes(
  p_count int,
  p_note text default ''
)
returns setof text
language plpgsql
security definer
set search_path = public
as $$
declare
  v_alphabet constant text := 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
  v_code text;
  v_made int := 0;
  v_guard int := 0;
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  if p_count is null or p_count < 1 or p_count > 50 then
    raise exception 'count must be between 1 and 50';
  end if;
  while v_made < p_count and v_guard < p_count * 30 loop
    v_guard := v_guard + 1;
    v_code := 'TC-' || (
      select string_agg(
               substr(v_alphabet, 1 + floor(random() * length(v_alphabet))::int, 1),
               '')
        from generate_series(1, 6)
    );
    begin
      insert into public.invite_codes (code, note, created_by)
      values (v_code, coalesce(p_note, ''), auth.uid());
      v_made := v_made + 1;
      return next v_code;
    exception when unique_violation then
      -- 撞码了，重掷一个。
    end;
  end loop;
  return;
end;
$$;

-- 邀请码列表：新码在前，带使用者用户名（方便站长对人）。
create or replace function public.admin_list_invite_codes()
returns table (
  code text,
  note text,
  created_at timestamptz,
  used_by uuid,
  used_at timestamptz,
  used_by_name text
)
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  return query
    select ic.code, ic.note, ic.created_at, ic.used_by, ic.used_at,
           p.username
      from public.invite_codes ic
      left join public.profiles p on p.id = ic.used_by
     order by ic.created_at desc
     limit 500;
end;
$$;

-- 作废一个未使用的邀请码（删行）。已用的作废不了，返回 false。
create or replace function public.admin_revoke_invite_code(p_code text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_deleted int;
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  delete from public.invite_codes
   where code = p_code and used_by is null;
  get diagnostics v_deleted = row_count;
  return v_deleted > 0;
end;
$$;

-- 存储用量估算：数据库总大小 + 文件存储对象大小合计。
-- 这是估算口径：数据库大小含索引与系统开销，文件大小按
-- 对象元数据里的 size 求和，和后台账单数字可能有小差别。
create or replace function public.admin_storage_usage()
returns table (db_bytes bigint, storage_bytes bigint)
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  return query
    select pg_database_size(current_database()),
           coalesce(
             (select sum((metadata->>'size')::bigint)
                from storage.objects), 0);
end;
$$;

-- 注销账号：删掉调用者自己的 auth 账号行，profiles 及关联
-- 数据靠外键级联一起清。密码验证在 App 端先做（重新登录
-- 验证通过才调这个函数）。存储桶里的文件不随级联删除，
-- 注销后成为孤儿文件，需要站长在后台手动清理。
create or replace function public.delete_my_account()
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then
    raise exception 'not signed in';
  end if;
  delete from auth.users where id = v_uid;
end;
$$;

revoke execute on function public.admin_create_invite_codes(int, text) from public, anon;
revoke execute on function public.admin_list_invite_codes() from public, anon;
revoke execute on function public.admin_revoke_invite_code(text) from public, anon;
revoke execute on function public.admin_storage_usage() from public, anon;
revoke execute on function public.delete_my_account() from public, anon;
grant execute on function public.admin_am_i() to authenticated;
grant execute on function public.admin_create_invite_codes(int, text) to authenticated;
grant execute on function public.admin_list_invite_codes() to authenticated;
grant execute on function public.admin_revoke_invite_code(text) to authenticated;
grant execute on function public.admin_storage_usage() to authenticated;
grant execute on function public.delete_my_account() to authenticated;

-- ---------- 8. 群管理：管理员/转让/禁言（§18.7） ----------
-- role 扩容：owner / admin / member。
do $$
declare
  v_name text;
begin
  select conname into v_name
    from pg_constraint
   where conrelid = 'public.group_members'::regclass
     and contype = 'c'
     and pg_get_constraintdef(oid) like '%role%';
  if v_name is not null then
    execute format('alter table public.group_members drop constraint %I', v_name);
  end if;
  alter table public.group_members
    add constraint group_members_role_check
    check (role in ('owner', 'admin', 'member'));
end $$;

alter table public.group_members
  add column if not exists muted_until timestamptz;
alter table public.groups
  add column if not exists all_muted boolean not null default false;

grant update (role, muted_until) on public.group_members to authenticated;
grant update (all_muted) on public.groups to authenticated;

-- 第 5 节的成员行守卫升级版：本人改昵称照旧放行；带
-- tuxun.admin_op 标志的管理操作（只有下面的 SECURITY
-- DEFINER 函数在验完权限后会设这个标志，且只在当前事务
-- 内有效）放行 role / muted_until 的变化；其余一律拒绝。
create or replace function public.guard_group_members_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if coalesce(current_setting('tuxun.admin_op', true), '') = 'on' then
      if new.group_id <> old.group_id
         or new.user_id <> old.user_id
         or new.joined_at is distinct from old.joined_at then
        raise exception 'member identity columns are immutable';
      end if;
      return new;
    end if;
    if new.group_id <> old.group_id
       or new.user_id <> old.user_id
       or new.role <> old.role
       or new.muted_until is distinct from old.muted_until
       or new.joined_at is distinct from old.joined_at then
      raise exception 'only nickname may change on a group member row';
    end if;
  end if;
  return new;
end;
$$;

-- 调用者在群里的角色（definer，绕开行级规则只答这一件事）。
create or replace function public.group_member_role(
  p_group_id uuid,
  p_uid uuid
)
returns text
language sql
security definer
set search_path = public
stable
as $$
  select role from public.group_members
   where group_id = p_group_id and user_id = p_uid;
$$;

-- 任命/取消管理员：仅群主。
create or replace function public.group_set_member_role(
  p_group_id uuid,
  p_user_id uuid,
  p_role text
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if public.group_member_role(p_group_id, auth.uid()) <> 'owner' then
    raise exception 'only the group owner can set roles';
  end if;
  if p_role not in ('admin', 'member') then
    raise exception 'role must be admin or member';
  end if;
  if p_user_id = auth.uid() then
    raise exception 'cannot change your own role here';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  update public.group_members
     set role = p_role
   where group_id = p_group_id and user_id = p_user_id;
  if not found then
    raise exception 'not a group member';
  end if;
end;
$$;

-- 禁言/解除禁言：群主可禁言任何成员；管理员只能禁言普通
-- 成员。p_until 为空 = 解除禁言。
create or replace function public.group_set_member_mute(
  p_group_id uuid,
  p_user_id uuid,
  p_until timestamptz
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_caller text := public.group_member_role(p_group_id, auth.uid());
  v_target text := public.group_member_role(p_group_id, p_user_id);
begin
  if v_target is null then
    raise exception 'not a group member';
  end if;
  if v_target = 'owner' then
    raise exception 'the group owner cannot be muted';
  end if;
  if v_caller = 'owner' then
    null;
  elsif v_caller = 'admin' and v_target = 'member' then
    null;
  else
    raise exception 'no permission to mute this member';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  update public.group_members
     set muted_until = p_until
   where group_id = p_group_id and user_id = p_user_id;
end;
$$;

-- 全体禁言开关：群主/管理员。
create or replace function public.group_set_all_muted(
  p_group_id uuid,
  p_muted boolean
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if public.group_member_role(p_group_id, auth.uid())
       not in ('owner', 'admin') then
    raise exception 'only owner or admin can set all-muted';
  end if;
  update public.groups
     set all_muted = coalesce(p_muted, false)
   where id = p_group_id;
end;
$$;

-- 转让群主：仅现群主；对方升 owner、自己降 admin、groups
-- 的 owner_id 一起改，三步同一事务。
create or replace function public.group_transfer_ownership(
  p_group_id uuid,
  p_new_owner uuid
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if public.group_member_role(p_group_id, auth.uid()) <> 'owner' then
    raise exception 'only the group owner can transfer ownership';
  end if;
  if public.group_member_role(p_group_id, p_new_owner) is null then
    raise exception 'new owner must be a group member';
  end if;
  if p_new_owner = auth.uid() then
    raise exception 'already the owner';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  update public.group_members
     set role = 'admin'
   where group_id = p_group_id and user_id = auth.uid();
  update public.group_members
     set role = 'owner'
   where group_id = p_group_id and user_id = p_new_owner;
  update public.groups
     set owner_id = p_new_owner
   where id = p_group_id;
end;
$$;

grant execute on function public.group_set_member_role(uuid, uuid, text) to authenticated;
grant execute on function public.group_set_member_mute(uuid, uuid, timestamptz) to authenticated;
grant execute on function public.group_set_all_muted(uuid, boolean) to authenticated;
grant execute on function public.group_transfer_ownership(uuid, uuid) to authenticated;

-- 发言判定（definer）：是成员、没在禁言期、全体禁言时是
-- 群主/管理员——三条都过才许发群消息。
create or replace function public.group_can_post(p_group_id uuid)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1
      from public.group_members gm
      join public.groups g on g.id = gm.group_id
     where gm.group_id = p_group_id
       and gm.user_id = auth.uid()
       and (gm.muted_until is null or gm.muted_until <= now())
       and (not g.all_muted or gm.role in ('owner', 'admin'))
  );
$$;

-- 群消息插入策略重建：发言管控落到服务器这一层。
drop policy if exists "group_messages_insert" on public.group_messages;
create policy "group_messages_insert" on public.group_messages
  for insert to authenticated
  with check (
    sender_id = auth.uid()
    and public.group_can_post(group_id)
  );

-- ---------- 9. 朋友圈补齐：视频 + 提醒谁看（§18.8） ----------
alter table public.moments
  add column if not exists video_path text;
alter table public.moments
  add column if not exists video_duration_sec int;
alter table public.moments
  add column if not exists remind_user_ids uuid[] not null default '{}';

-- 读策略再升级：作者、被提醒者（不论可见范围，提醒本身
-- 就是作者主动点名）、或 public 动态的已接受好友。
drop policy if exists "moments_read" on public.moments;
create policy "moments_read" on public.moments
  for select to authenticated
  using (
    author_id = auth.uid()
    or auth.uid() = any(remind_user_ids)
    or (
      visibility = 'public'
      and exists (
        select 1 from public.friendships f
        where f.status = 'accepted'
          and ((f.requester_id = auth.uid() and f.addressee_id = author_id)
            or (f.addressee_id = auth.uid() and f.requester_id = author_id))
      )
    )
  );

-- ---------- 10. 云备份桶（§18.15） ----------
insert into storage.buckets (id, name, public)
values ('backups', 'backups', false)
on conflict (id) do nothing;

drop policy if exists "backups_insert_own" on storage.objects;
create policy "backups_insert_own" on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'backups'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "backups_read_own" on storage.objects;
create policy "backups_read_own" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'backups'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "backups_update_own" on storage.objects;
create policy "backups_update_own" on storage.objects
  for update to authenticated
  using (
    bucket_id = 'backups'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "backups_delete_own" on storage.objects;
create policy "backups_delete_own" on storage.objects
  for delete to authenticated
  using (
    bucket_id = 'backups'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

-- =====================================================================
-- 11. Announcement writes for admins too (§18.7): the groups row
--     UPDATE policy stays owner-only, so admins go through this
--     definer function, which checks the caller's group role.
-- =====================================================================
create or replace function public.group_set_announcement(p_group uuid, p_text text)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if public.group_member_role(p_group, auth.uid()) not in ('owner', 'admin') then
    raise exception 'only the owner or an admin can edit the announcement';
  end if;
  update public.groups
     set announcement = left(coalesce(p_text, ''), 500),
         announcement_at = now()
   where id = p_group;
end;
$$;
revoke all on function public.group_set_announcement(uuid, text) from public, anon;
grant execute on function public.group_set_announcement(uuid, text) to authenticated;
