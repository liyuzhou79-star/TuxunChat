-- ============================================================
-- 聊天 App 后端结构 v5：审计修复策略收紧（Supabase / Postgres）
-- 用法：先跑完 schema.sql、schema-v2.sql、schema-v3.sql、
--       schema-v4-grants.sql，再在 SQL Editor 里整段粘贴本
--       文件，点 Run。站长只需再跑这一份。
-- 可重复运行：重复跑不会报错，也不会动已有业务数据（第 2 节
--       的数据迁移是 insert-select + on conflict do nothing，
--       第二次跑时源栏已被删、自动跳过）。
-- 内容（对应 2026-12-01 全面审计 AUDIT-191）：
--   1. profiles 列级 UPDATE 收权（A3：activated/username 不给改）
--   2. key_backup 拆到 profile_secrets 表（B1：备份只许自己读写）
--   3. friendships 更新守卫触发器（A2：防自批好友申请/伪造关系）
--   4. messages 更新守卫触发器（B2：收方只许改回执时间）
--   5. group_members 插入策略补 role 限制（C5）
--   6. friendships 登记实时推送（C11：好友申请即时提醒）
-- 配套口径：App v1.9.2 起密钥备份的上传/读取走 profile_secrets；
--       本文件没跑时备份上传会静默失败（本机仍存一份，不丢）。
-- ============================================================

-- ---------- 1. profiles 列级收权（A3） ----------
-- 原 v4 给的是整表 update，配合「只能改自己行」的行级策略，
-- 等于谁都能把自己的 activated 改成 true，绕过邀请码激活。
-- 改法：先收回整表 update，再按列只授 App 真正要改的三列。
-- username（防改名冒充）与 activated（只许核销函数以定义者
-- 身份改，列级授权管不到函数属主）不在清单里。
revoke update on public.profiles from authenticated;
grant update (display_name, avatar_path, public_key)
  on public.profiles to authenticated;

-- ---------- 2. 密钥备份拆独立表（B1） ----------
-- 原 key_backup 挂在 profiles 上，而 profiles 是全员可读的
-- （搜人/取公钥要用），等于每个人的恢复备份 blob 全员可下载
-- 离线爆破。拆到 profile_secrets：行级策略只许本人读写自己行。
create table if not exists public.profile_secrets (
  user_id    uuid primary key references public.profiles (id) on delete cascade,
  key_backup text not null,
  updated_at timestamptz not null default now()
);

alter table public.profile_secrets enable row level security;

-- 只许读写自己那一行
drop policy if exists "profile_secrets_own" on public.profile_secrets;
create policy "profile_secrets_own" on public.profile_secrets
  for all to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

grant select, insert, update, delete on public.profile_secrets to authenticated;

-- 存量迁移：把 profiles.key_backup 里已有的备份搬过来，再删旧栏。
-- 本段可重复运行：旧栏删掉后整段自动跳过。
do $$
begin
  if exists (
    select 1 from information_schema.columns
     where table_schema = 'public'
       and table_name = 'profiles'
       and column_name = 'key_backup'
  ) then
    insert into public.profile_secrets (user_id, key_backup)
      select id, key_backup from public.profiles
       where key_backup is not null and key_backup <> ''
      on conflict (user_id) do nothing;
    alter table public.profiles drop column key_backup;
  end if;
end $$;

-- ---------- 3. friendships 更新守卫（A2） ----------
-- 行级策略只能管「哪一行」，管不了「哪一列怎么变」：原策略下
-- 申请方能自己把 status 改成 accepted，甚至改掉对方 id。
-- 守卫口径（仅在 API 上下文即 auth.uid() 非空时生效，后台
-- SQL Editor 手工处理不受限）：
--   * requester_id / addressee_id / created_at 永不许变；
--   * status 变化只许被申请方（addressee）做，且只许
--     pending -> accepted / blocked 两条路；
--   * 申请方想撤回走删行（delete 策略本来就允许双方删）。
create or replace function public.guard_friendships_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.requester_id <> old.requester_id
       or new.addressee_id <> old.addressee_id
       or new.created_at <> old.created_at then
      raise exception 'friendship parties and created_at are immutable';
    end if;
    if new.status is distinct from old.status then
      if auth.uid() <> old.addressee_id then
        raise exception 'only the addressee can change friendship status';
      end if;
      if not (old.status = 'pending' and new.status in ('accepted', 'blocked')) then
        raise exception 'illegal friendship status transition';
      end if;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists friendships_update_guard on public.friendships;
create trigger friendships_update_guard
  before update on public.friendships
  for each row execute function public.guard_friendships_update();

-- ---------- 4. messages 更新守卫（B2） ----------
-- 回执策略只限「收方能改自己收到的行」，不限列：收方原本能
-- 改 ciphertext/sender_id，把消息伪造成第三人发的、或毁掉
-- 双方共用的唯一一行。守卫口径：API 上下文里更新消息行时，
-- 除 delivered_at / read_at 外所有列必须与旧值一致。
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
      raise exception 'only delivered_at/read_at may change on a message';
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists messages_update_guard on public.messages;
create trigger messages_update_guard
  before update on public.messages
  for each row execute function public.guard_messages_update();

-- ---------- 5. group_members 插入策略补 role 限制（C5） ----------
-- 原策略只验「插入者是群主或成员」，不验 role：普通成员邀请
-- 新人时能把 role 写成 owner，成员名单里冒出假群主（真实权限
-- 看 groups.owner_id，不夺权，但能唬人）。重建策略：插入者
-- 不是群主时，role 必须是 member；群主建群写自己的 owner 行
-- 不受影响。
drop policy if exists "group_members_insert" on public.group_members;
create policy "group_members_insert" on public.group_members
  for insert to authenticated
  with check (
    (
      exists (
        select 1 from public.groups g
         where g.id = group_id and g.owner_id = auth.uid()
      )
      or public.is_group_member(group_id)
    )
    and (
      role = 'member'
      or exists (
        select 1 from public.groups g
         where g.id = group_id and g.owner_id = auth.uid()
      )
    )
  );

-- ---------- 6. friendships 登记实时推送（C11） ----------
-- 让新好友申请能即时推给在线的被申请方（App 侧订阅后刷新
-- 通讯录/新的朋友列表，不再靠重进页面）。
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'friendships'
  ) then
    alter publication supabase_realtime add table public.friendships;
  end if;
end $$;
