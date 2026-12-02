-- schema-v23：群邀请链接＋二维码（设计卡 §92）。
--
-- 只写文件、不跑库：跑库要站长亲口授权，主会话接手。
-- 与 v19／v20／v21／v22 的先后无关；v19／v20／v21／v22 四文件一字不改。
--
-- 内容：
--   1) 新表 group_invite_links：一个群同一时间只有一条有效链接，
--      以 group_id 为主键；重新生成＝换 token，旧 token 当即查不到。
--   2) 新表 group_join_requests：入群申请，一人一行（unique
--      (group_id, user_id)），状态 pending／approved／rejected，
--      拒绝也留记录；申请人可再扫链接重新申请（rejected 复活为
--      pending）。
--   3) 新 RPC group_invite_link() / group_invite_preview() /
--      group_join_apply() / group_join_decide()：全部 security
--      definer，revoke public/anon，只授 authenticated；两表对
--      authenticated 零直写（与 TCPay 表同口径）。
--
-- 加密边界（§92.0，写死在这里，审这个文件先看这段）：
--   四个函数没有一个碰 group_keys 表。链接里只有
--   tuxunchat://group/<32 位十六进制令牌>，令牌只认群身份，
--   不带群密钥、不带任何解密材料。批准只插成员行；发密钥是
--   批准人的 App 随后调现有自愈补封装（healWraps），新成员
--   的副本由批准人本地用对方公钥封装。服务器永远不见群密钥
--   明文，也见不到消息原文。
--
-- 权限口径（§92.1）：
--   链接生成／重新生成：任何本群成员都能做（微信同款：群二维
--   码是谁都能分享的；它只是申请通道，不是成员资格）。
--   审核（同意／拒绝）：只有群主或管理员（is_group_admin）。
--   申请：任何登录用户凭有效 token 都能申请，不必先是好友。

-- ---------- 0. 群主／管理员判定（策略与函数共用） ----------

create or replace function public.is_group_admin(p_group_id uuid)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.groups g
     where g.id = p_group_id and g.owner_id = auth.uid()
  ) or exists (
    select 1 from public.group_members gm
     where gm.group_id = p_group_id
       and gm.user_id = auth.uid()
       and gm.role = 'admin'
  );
$$;

-- ---------- 1. 邀请链接表 ----------

create table if not exists public.group_invite_links (
  group_id   uuid not null primary key references public.groups (id) on delete cascade,
  token      text not null unique,
  created_by uuid not null references public.profiles (id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.group_invite_links enable row level security;

drop policy if exists "group_invite_links_members" on public.group_invite_links;
create policy "group_invite_links_members" on public.group_invite_links
  for select to authenticated
  using (public.is_group_member(group_id));

-- 读只给 authenticated；直写一律不给（本系统故意，见 v19 文件头）。
grant select on public.group_invite_links to authenticated;
revoke insert, update, delete on public.group_invite_links from authenticated;

-- ---------- 2. 入群申请表 ----------

create table if not exists public.group_join_requests (
  id          uuid primary key default gen_random_uuid(),
  group_id    uuid not null references public.groups (id) on delete cascade,
  user_id     uuid not null references public.profiles (id) on delete cascade,
  status      text not null default 'pending'
              check (status in ('pending', 'approved', 'rejected')),
  created_at  timestamptz not null default now(),
  decided_by  uuid references public.profiles (id),
  decided_at  timestamptz,
  unique (group_id, user_id)
);

create index if not exists group_join_requests_group_idx
  on public.group_join_requests (group_id, created_at);

alter table public.group_join_requests enable row level security;

-- 申请人看自己的行；本群的群主／管理员看本群全部行；其余人看不到。
drop policy if exists "group_join_requests_read" on public.group_join_requests;
create policy "group_join_requests_read" on public.group_join_requests
  for select to authenticated
  using (
    user_id = auth.uid()
    or public.is_group_admin(group_id)
  );

-- 读只给 authenticated；直写一律不给（申请与审批只走下面四个函数）。
grant select on public.group_join_requests to authenticated;
revoke insert, update, delete on public.group_join_requests from authenticated;

-- ---------- 3. 邀请链接 RPC ----------

-- 取本群当前链接（没有就生成一个）；p_regenerate 为真则换一条新
-- 链接，旧 token 当即失效。返回 {token, created_at}。
create or replace function public.group_invite_link(p_group uuid, p_regenerate boolean default false)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.group_invite_links%rowtype;
  v_token text;
  v_attempt int := 0;
begin
  if v_uid is null then
    raise exception 'not signed in';
  end if;
  if not public.is_group_member(p_group) then
    raise exception 'not a group member';
  end if;

  if not p_regenerate then
    select * into v_row from public.group_invite_links
     where group_id = p_group;
    if found then
      return jsonb_build_object('token', v_row.token, 'created_at', v_row.created_at);
    end if;
  end if;

  -- 生成新 token：32 位小写十六进制；撞 UNIQUE 最多重试 3 次。
  loop
    v_attempt := v_attempt + 1;
    v_token := md5(gen_random_uuid()::text || clock_timestamp()::text);
    begin
      insert into public.group_invite_links (group_id, token, created_by, updated_at)
      values (p_group, v_token, v_uid, now())
      on conflict (group_id) do update
        set token = excluded.token,
            created_by = excluded.created_by,
            updated_at = now()
      returning * into v_row;
      return jsonb_build_object('token', v_row.token, 'created_at', v_row.created_at);
    exception when unique_violation then
      if v_attempt >= 3 then raise; end if;
    end;
  end loop;
end;
$$;

revoke all on function public.group_invite_link(uuid, boolean) from public, anon;
grant execute on function public.group_invite_link(uuid, boolean) to authenticated;

-- 凭 token 看群资料：群名、人数、群主名，以及调用者本人在该群的
-- 身份（是不是成员、有没有待审核／已通过／被拒绝的申请）。
-- token 无效回 NULL（不是报错——客户端据此说「链接失效了」）。
create or replace function public.group_invite_preview(p_token text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_link public.group_invite_links%rowtype;
  v_group public.groups%rowtype;
  v_owner_name text;
  v_count bigint;
  v_status text;
begin
  select * into v_link from public.group_invite_links
   where token = p_token;
  if not found then
    return null;
  end if;
  select * into v_group from public.groups where id = v_link.group_id;
  if not found then
    return null;
  end if;
  select coalesce(nullif(p.display_name, ''), p.username)
    into v_owner_name
    from public.profiles p where p.id = v_group.owner_id;
  select count(*) into v_count
    from public.group_members where group_id = v_link.group_id;
  select status into v_status from public.group_join_requests
   where group_id = v_link.group_id and user_id = auth.uid();
  return jsonb_build_object(
    'group_id', v_link.group_id,
    'name', v_group.name,
    'member_count', v_count,
    'owner_name', coalesce(v_owner_name, ''),
    'is_member', public.is_group_member(v_link.group_id),
    'my_status', v_status
  );
end;
$$;

revoke all on function public.group_invite_preview(text) from public, anon;
grant execute on function public.group_invite_preview(text) to authenticated;

-- 凭 token 申请入群：已是成员回 member；已有 pending 行回
-- pending（不重复插）；rejected 行复活为 pending；否则插新行。
-- 返回 {group_id, status}。
create or replace function public.group_join_apply(p_token text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_link public.group_invite_links%rowtype;
  v_req public.group_join_requests%rowtype;
begin
  if v_uid is null then
    raise exception 'not signed in';
  end if;
  select * into v_link from public.group_invite_links
   where token = p_token;
  if not found then
    raise exception 'invalid invite link';
  end if;
  if public.is_group_member(v_link.group_id) then
    return jsonb_build_object('group_id', v_link.group_id, 'status', 'member');
  end if;
  select * into v_req from public.group_join_requests
   where group_id = v_link.group_id and user_id = v_uid;
  if found then
    if v_req.status = 'pending' then
      return jsonb_build_object('group_id', v_link.group_id, 'status', 'pending');
    elsif v_req.status = 'rejected' then
      update public.group_join_requests
         set status = 'pending',
             created_at = now(),
             decided_by = null,
             decided_at = null
       where id = v_req.id;
      return jsonb_build_object('group_id', v_link.group_id, 'status', 'pending');
    else
      return jsonb_build_object('group_id', v_link.group_id, 'status', v_req.status);
    end if;
  end if;
  insert into public.group_join_requests (group_id, user_id, status)
  values (v_link.group_id, v_uid, 'pending');
  return jsonb_build_object('group_id', v_link.group_id, 'status', 'pending');
end;
$$;

revoke all on function public.group_join_apply(text) from public, anon;
grant execute on function public.group_join_apply(text) to authenticated;

-- 审批一条申请：只有本群的群主／管理员能调。非 pending 行直接回
-- 现有状态（幂等，后到的决定不重复插成员行）。批准＝插成员行
-- （role 一律 member）＋状态 approved；拒绝＝只改状态。
-- 注意：本函数不写 group_keys——发密钥是批准人的 App 随后走
-- 现有自愈补封装（见设计卡 §92.0）。
create or replace function public.group_join_decide(p_request_id uuid, p_approve boolean)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_req public.group_join_requests%rowtype;
begin
  if v_uid is null then
    raise exception 'not signed in';
  end if;
  select * into v_req from public.group_join_requests where id = p_request_id;
  if not found then
    raise exception 'request not found';
  end if;
  if not public.is_group_admin(v_req.group_id) then
    raise exception 'only owner or admin';
  end if;
  if v_req.status <> 'pending' then
    return jsonb_build_object(
      'group_id', v_req.group_id, 'user_id', v_req.user_id, 'status', v_req.status);
  end if;
  if p_approve then
    insert into public.group_members (group_id, user_id, role)
    values (v_req.group_id, v_req.user_id, 'member')
    on conflict (group_id, user_id) do nothing;
    update public.group_join_requests
       set status = 'approved', decided_by = v_uid, decided_at = now()
     where id = p_request_id;
    return jsonb_build_object(
      'group_id', v_req.group_id, 'user_id', v_req.user_id, 'status', 'approved');
  else
    update public.group_join_requests
       set status = 'rejected', decided_by = v_uid, decided_at = now()
     where id = p_request_id;
    return jsonb_build_object(
      'group_id', v_req.group_id, 'user_id', v_req.user_id, 'status', 'rejected');
  end if;
end;
$$;

revoke all on function public.group_join_decide(uuid, boolean) from public, anon;
grant execute on function public.group_join_decide(uuid, boolean) to authenticated;

-- ============================================================
-- 验证 SQL（只读；逐条跑，期望写在每条后面）
-- ============================================================
-- select to_regclass('public.group_invite_links'),
--        to_regclass('public.group_join_requests');
--   → 两行都非 null
-- select tablename, rowsecurity from pg_tables
--  where schemaname = 'public'
--    and tablename in ('group_invite_links', 'group_join_requests');
--   → 两行，rowsecurity = true
-- select has_table_privilege('authenticated',
--          'public.group_invite_links', 'select');
--   → true
-- select has_table_privilege('authenticated',
--          'public.group_invite_links', 'insert');
--   → false（直写一律不给，见文件头）
-- select has_table_privilege('authenticated',
--          'public.group_join_requests', 'select');
--   → true
-- select has_table_privilege('authenticated',
--          'public.group_join_requests', 'insert');
--   → false
-- select proname, prosecdef from pg_proc
--  where pronamespace = 'public'::regnamespace
--    and proname in ('is_group_admin', 'group_invite_link',
--      'group_invite_preview', 'group_join_apply', 'group_join_decide')
--  order by proname;
--   → 5 行，全部 prosecdef = true
-- select has_function_privilege('authenticated',
--          'public.group_invite_link(uuid, boolean)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.group_invite_preview(text)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.group_join_apply(text)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.group_join_decide(uuid, boolean)', 'execute');
--   → true
-- select has_function_privilege('anon',
--          'public.group_invite_link(uuid, boolean)', 'execute');
--   → false
-- select has_function_privilege('anon',
--          'public.group_invite_preview(text)', 'execute');
--   → false
-- select has_function_privilege('anon',
--          'public.group_join_apply(text)', 'execute');
--   → false
-- select has_function_privilege('anon',
--          'public.group_join_decide(uuid, boolean)', 'execute');
--   → false
-- select count(*) from pg_proc
--  where pronamespace = 'public'::regnamespace
--    and proname like 'group\_%'
--    and prosrc like '%group_keys%';
--   → 0（四个新函数没有一个碰 group_keys 表，见文件头加密边界）
