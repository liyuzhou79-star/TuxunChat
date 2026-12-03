-- ============================================================
-- 聊天 App 后端结构 v25：建群走 SECURITY DEFINER 函数
-- （2026-12-03 站长 13:34 真机再报建群失败）
-- 用法：在 SQL Editor 整段粘贴运行。可重复运行。
-- 不删任何行、不改任何现有策略、不碰 v19–v24。
--
-- 案情（线上只读实查 2026-12-03 13:40–13:50 + 客户端源码定案）：
-- 13:34:47（台北时间）那次建群，groups 行已写入（id
-- 67fcaa3e-42c7-4ae0-9320-0f8c0d72c30f），group_members 仍是
-- 0 行；App 报错 new row violates row-level security policy
-- for table "group_members"。02:18 那次的孤儿群
-- 6e38f74f-4f74-4d35-9442-87fdd3f0658d 至今仍是 0 成员。
-- 线上真实策略（pg_policies 回读）：
--   group_members_insert 的 with_check 是三项 AND：
--     (群主 EXISTS OR is_group_member)
--     AND (role='member' OR 群主 EXISTS)
--     AND (role<>'owner' OR user_id=auth.uid())
--   v18 补的 group_members_read 是 SELECT 策略——它管回读，
--   管不了 INSERT 本身，所以 v18 没兜住这次失败。
--   客户端送的行按纸面应全过（群主行 role='owner' 且
--   user_id 就是 auth.uid()，朋友行 role='member'），
--   但线上照样被拒；到底是哪一项 AND 子项为假，仅凭
--   库内查询无法证明（不知道 App 当时那次请求的实际
--   auth.uid() 与行内容）。继续在策略上打补丁是猜。
--
-- 本文件换一条路，不再猜：建群的 groups 行＋成员行改走
-- SECURITY DEFINER 函数 create_group_with_members，函数
-- 内用 auth.uid() 当群主、一次写完两表，RLS 不再对建群
-- 的第一步设卡（与 v6 §18.7 群管理走 SECURITY DEFINER
-- RPC 是同一路数）。直接插 group_members 的旧路一根
-- 汗毛不动：邀请新人进已有群（邀请人已是成员，
-- is_group_member 为真）本来就走得通，不动它。
-- 客户端随后在 v2.3.47 把 createGroup 改成调这个函数
-- （群名＋被邀人 id 列表进，群 id 出），其余流程
-- （群密钥封装、KEY_ROWS）一点不变。
-- ============================================================

create or replace function public.create_group_with_members(
  p_name text,
  p_member_ids uuid[]
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  v_owner uuid := auth.uid();
  v_group_id uuid := gen_random_uuid();
  v_member uuid;
  v_count int := 0;
begin
  if v_owner is null then
    raise exception 'not authenticated';
  end if;

  -- 被邀人去重、去掉群主自己；至少 2 人才成群（与客户端
  -- GroupCreateLogic 的群主＋至少 2 好友规则一致）。
  select count(*) into v_count
    from (select distinct unnest(p_member_ids) as uid) d
   where uid is not null and uid <> v_owner;
  if v_count < 2 then
    raise exception 'need at least 2 invitees';
  end if;

  insert into public.groups (id, name, owner_id)
  values (v_group_id, p_name, v_owner);

  insert into public.group_members (group_id, user_id, role)
  values (v_group_id, v_owner, 'owner');

  for v_member in
    select distinct unnest(p_member_ids)
      from (select 1) s
     where unnest is not null and unnest <> v_owner
  loop
    insert into public.group_members (group_id, user_id, role)
    values (v_group_id, v_member, 'member');
  end loop;

  return v_group_id;
end;
$$;

revoke all on function public.create_group_with_members(text, uuid[])
  from public;
grant execute on function public.create_group_with_members(text, uuid[])
  to authenticated;

-- ---------- 跑后核查 ----------
-- 1) 函数应在位且是 security definer（prosecdef 应为 t）
select proname, prosecdef
  from pg_proc
 where proname = 'create_group_with_members';
-- 2) authenticated 应有执行权（应为 t；anon 应为 f）
select has_function_privilege('authenticated',
         'public.create_group_with_members(text, uuid[])', 'execute')
  as authenticated_can_execute;
select has_function_privilege('anon',
         'public.create_group_with_members(text, uuid[])', 'execute')
  as anon_can_execute;
-- 3) 孤儿群应仍是这两行（本文件不删任何群，只核对）：
--    67fcaa3e-42c7-4ae0-9320-0f8c0d72c30f（13:34，0 成员）
--    6e38f74f-4f74-4d35-9442-87fdd3f0658d（02:18，0 成员）
select g.id, g.created_at,
       (select count(*) from public.group_members gm
         where gm.group_id = g.id) as member_count
  from public.groups g
 where g.created_at > now() - interval '12 hours'
 order by g.created_at desc;
