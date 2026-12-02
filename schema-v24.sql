-- schema-v24.sql — 群管理补齐（v2.3.31，设计卡 §93）
--
-- 只写不跑：跑库要站长亲口授权，由主会话接手。跑库顺序：v23 在前、
-- v24 在后；但本文件写得能独立于 v23 跑——§3 的发布步骤先判表存在，
-- v23 未跑时跳过不炸库，v23 跑完后重跑本文件即补上。
--
-- 本文件三节，每节都只改它自己负责的东西：
--   §1 转让改口径：旧群主降为普通成员（v6 是降为管理员）。
--   §2 踢人策略放宽到管理员（成员删除＋密钥副本删除两条策略）。
--   §3 入群申请表进 realtime 发布（邀请页实时刷新靠它；没它时
--       App 内 20 秒轮询兜底，见 §93.4）。
-- 密钥口径不变：转让／任免不换群密钥（成员集合不变，group_keys
-- 一行不碰）；踢人仍走客户端现有轮换。
-- v19–v23 一字不改。

-- ---------- §1 转让群主：仅现群主；对方升 owner、自己降 member、
-- ---------- groups 的 owner_id 一起改，三步同一事务。
-- 与 schema-v6 的同名函数逐行相同，只改一步：旧群主那行
-- role = 'member'（v6 是 'admin'）。create or replace 不丢授权
--（v6 已授 authenticated，v13 已 revoke anon／public）。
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
     set role = 'member'
   where group_id = p_group_id and user_id = auth.uid();
  update public.group_members
     set role = 'owner'
   where group_id = p_group_id and user_id = p_new_owner;
  update public.groups
     set owner_id = p_new_owner
   where id = p_group_id;
end;
$$;

grant execute on function public.group_transfer_ownership(uuid, uuid) to authenticated;

-- ---------- §2 踢人策略放宽到管理员 ----------
-- 删成员三条路：自己退群；群主踢人（群主踢不了自己——群主只能解散）；
-- 管理员踢普通成员（目标行 role = 'member' 这一条同时拦住三者：
-- 管理员踢不了群主、踢不了别的管理员、踢不了自己）。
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
    or (
      role = 'member'
      and exists (
        select 1 from public.group_members gm
         where gm.group_id = group_members.group_id
           and gm.user_id = auth.uid()
           and gm.role = 'admin'
      )
    )
  );

-- 删密钥副本：删自己的（退群清理），或群主删（踢人后清掉被踢者的副本），
-- 或管理员删普通成员的副本（与上面同一条线：目标须是普通成员）。
drop policy if exists "group_keys_delete" on public.group_keys;
create policy "group_keys_delete" on public.group_keys
  for delete to authenticated
  using (
    user_id = auth.uid()
    or exists (
      select 1 from public.groups g
       where g.id = group_id and g.owner_id = auth.uid()
    )
    or (
      exists (
        select 1 from public.group_members gm
         where gm.group_id = group_keys.group_id
           and gm.user_id = group_keys.user_id
           and gm.role = 'member'
      )
      and exists (
        select 1 from public.group_members me
         where me.group_id = group_keys.group_id
           and me.user_id = auth.uid()
           and me.role = 'admin'
      )
    )
  );

-- ---------- §3 入群申请表进 realtime 发布 ----------
-- schema-v3 同款 DO 守卫惯用法。先判表存在：v23 未跑时
-- group_join_requests 表不存在，alter publication 会炸库——
-- 表不存在就跳过，v23 跑完后重跑本文件即补上。
do $$
begin
  if exists (
    select 1 from pg_tables
     where schemaname = 'public'
       and tablename = 'group_join_requests'
  ) and not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'group_join_requests'
  ) then
    alter publication supabase_realtime add table public.group_join_requests;
  end if;
end $$;

-- ---------- 跑后核查（只读，逐条跑） ----------
-- 1) 转让函数是新口径：旧群主那行应为 member。
--    select pg_get_functiondef(oid) from pg_proc
--     where proname = 'group_transfer_ownership';
--    （定义里应有 "set role = 'member'"，且只有一处 role 赋值给
--    auth.uid() 的行；新群主那行仍是 "set role = 'owner'"。）
-- 2) 两条删除策略含管理员分支：
--    select policyname, pg_get_expr(qual, 'public.group_members'::regclass)
--      from pg_policies where tablename = 'group_members' and cmd = 'DELETE';
--    select policyname, pg_get_expr(qual, 'public.group_keys'::regclass)
--      from pg_policies where tablename = 'group_keys' and cmd = 'DELETE';
--    （两条定义的 using 里都应出现 role = 'admin'。）
-- 3) （v23 已跑时）申请表已进 realtime 发布：
--    select 1 from pg_publication_tables
--     where pubname = 'supabase_realtime'
--       and schemaname = 'public'
--       and tablename = 'group_join_requests';
-- 4) 转让函数仍只授 authenticated：
--    select has_function_privilege('authenticated',
--      'public.group_transfer_ownership(uuid, uuid)', 'execute');
--    select has_function_privilege('anon',
--      'public.group_transfer_ownership(uuid, uuid)', 'execute');
--    （应为 true／false。）
-- 5) 密钥表零写：本文件不含 "insert into public.group_keys"、
--    "update public.group_keys"、"delete from public.group_keys"。
