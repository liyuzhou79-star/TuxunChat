-- TuxunChat schema v32 —— TXBot 第三阶段：群 @ 前置与权限升级
-- （设计卡 §172）
--
-- 顺序（写死）：v30 → v31 → v32。本文件排在 schema-v31 之后
-- 跑：v31 的四张 txbot 表与 RPC 必须先在位，本文件只做显式
-- alter / supersede，不原地补 v31（v31 若先跑，create-if-not-
-- exists 式的补丁会悄悄失效；显式 alter 在 v31 跑没跑两种
-- 情况下都成立，但顺序仍不许乱，免得日后对账对不上）。
-- v30 尚未运行、v31 尚未运行时，跑后台的次序是先 v30
-- （商家鉴权版，设好商家密钥哈希）、再 v31、最后本文件。
--
-- 本文件一次到位：
--   1) groups 加两列：bot_join_blocked（群主开关「禁止 AI
--      机器人入群」，§172.1）与 key_rotation_pending（解绑
--      踢群后等剩余成员客户端轮换群密钥的标记，§172.2）。
--      两列都只能经本文件的 security definer RPC 改：groups
--      表上有历史的表级 update 授权（schema-v4），群主直写
--      REST 本可绕过 RPC 把 key_rotation_pending 自己清掉
--      假装已轮换，所以加 BEFORE UPDATE 守卫触发器——这两
--      列的变化只认 tuxun.admin_op 标志（只有本文件验完
--      权限的 definer 函数会设，只在当前事务内有效，同
--      schema-v6 群成员行守卫的机制，不打架：那道守卫管
--      group_members 行，这道只管 groups 的这两列，其余列
--      改名/公告/全员禁言/阅后即焚/转让群主一律放行）。
--   2) scope 放开 owner_dm_and_group_mention：txbot_pair_
--      sessions / txbot_bindings 的 scope check 约束 alter
--      （v31 建表时约束未命名，Postgres 自动名是
--      txbot_pair_sessions_scope_check /
--      txbot_bindings_scope_check；本文件不赌名字，按约束
--      定义文本定位后 drop 再以同名重加，两值都认）。
--   3) txbot_pair_create 加 p_scope 参数：旧签名
--      (text) 先显式 drop、只留新签名
--      (text, text default 'owner_dm_and_group_mention')。
--      为什么必须 drop：两个重载并存时，只带 p_device_label
--      的旧桥调用在 Postgres 函数解析里同时命中旧签名与
--      带默认值的的新签名，报 ambiguous 不确定；只留一个
--      签名时 PostgREST 按名匹配、缺的 p_scope 用默认值，
--      旧桥（2.3.107 ZIP）原样能调、新桥带 p_scope 也能
--      调。默认值是新 scope（§172.0 新配对默认含群 @）；
--      旧桥不带 p_scope 建出的码也会是新 scope，但主人
--      确认前在确认页看到的权限来自 txbot_pair_preview
--      返回的 scope，确认即知情，不存在静默升级。已绑定
--      Bot 重新建码只许在「请求的 scope 与现绑定不同」
--      时（权限升级/降级重新确认，§172.0）；同 scope 重复
--      建码仍拒 bound_other，未绑定照旧可建。
--   4) txbot_pair_confirm supersede：写 session 的 scope；
--      同 Bot 同主人的升级确认不算 already_bound /
--      bound_other（现绑定就是这一对时放行并更新 scope，
--      暂停状态保留、不借升级偷偷恢复）；绑了别的 Bot /
--      Bot 绑了别人才拒。txbot_pair_preview /
--      txbot_status 在 v31 已返回 scope，不重写；
--      txbot_self_status 在 v31 把 scope 写死
--      owner_dm_only，本文件 supersede 改为回现绑定的
--      真 scope（桥群 @ 的 fail-closed 依据，§172.4）。
--   5) group_set_bot_join_blocked(p_group_id, p_blocked)：
--      仅群主（groups.owner_id 本人）可改，管理员不可，
--      否决权归群主（§172.1）。
--   6) group_members BEFORE INSERT 触发器：被拉者是已登记
--      Bot（txbot_bots 有行且未 deleted）且该群
--      bot_join_blocked → raise 'txbot: bot_join_blocked'。
--      覆盖直邀 insert、邀请链接审批
--      （group_join_decide 内的 insert）、建群带人
--      （create_group_with_members 内的 insert）全部入群
--      路，不只藏按钮。触发器函数 security definer：
--      txbot_bots 对 authenticated 零直读，invoker 身份
--      查它会先撞权限错误。既有
--      group_members_insert_defaults_guard（schema-v13，
--      填 muted_until/nickname 默认值）与本触发器互不
--      干涉，执行顺序无所谓。
--   7) txbot_unbind / txbot_delete supersede：同一事务内
--      删 Bot 的 group_members 与 group_keys 行、受影响
--      群置 key_rotation_pending=true（服务端不能生成群
--      密钥，生成即服务器知钥、破 E2EE；轮换由剩余成员
--      客户端做，§172.2），其余解绑/删除语义与 v31
--      一字不变。返回值多带 groups_removed 计数。
--      边界老实话：Bot 若是某群群主（被转让过），解绑
--      同样删它的成员行，该群 owner_id 仍指 Bot——群还
--      在、管理员可轮换密钥，但群主位空转；本文件不
--      发明自动转让，站长后台可手动处理。
--   8) group_clear_rotation_pending(p_group_id)：群主/
--      管理员轮换成功后清标记（普通成员不可）。
--   9) txbot_is_bot(p_user_id) 只回布尔（已登记且未
--      deleted，不露主人）；txbot_group_bots(p_group_id)
--      只回该群 Bot 成员 id 的 jsonb 数组，非成员调用
--      回空数组（不泄露名单）。
--
-- 授权照 v15 教训同批带齐：新/supersede 的 RPC 逐个
-- revoke public / anon、grant execute to authenticated；
-- 两个触发器函数不授任何人（触发器调用不查 execute
-- 权限，同既有 guard 触发器口径）。groups 新列的 select
-- 走既有表级授权（成员读群行本就可见），不另开直写口。
--
-- 本文件只写不跑：跑后台是站长在 Supabase 后台粘贴执行
-- 的事（或点头由助理跑）。v32 跑完之前，客户端群管理页
-- 的禁止入群开关会明说「服务器还差一步」，成员机器人
-- 标记与入群系统行诚实降级不出现，绝不假装已开通。

-- ---------- 1. groups 两列 ----------

alter table public.groups
  add column if not exists bot_join_blocked boolean not null default false;
alter table public.groups
  add column if not exists key_rotation_pending boolean not null default false;

-- 这两列只认 admin_op 标志的变化（见文件头第 1 条）。
-- auth.uid() 为空是后台维护（SQL Editor / service role），
-- 放行；其余列的变化一律放行，不碰既有写路。
create or replace function public.guard_groups_txbot_columns()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if auth.uid() is not null
     and coalesce(current_setting('tuxun.admin_op', true), '') <> 'on'
     and (new.bot_join_blocked is distinct from old.bot_join_blocked
          or new.key_rotation_pending is distinct from old.key_rotation_pending)
  then
    raise exception 'txbot: protected group column';
  end if;
  return new;
end;
$$;

drop trigger if exists groups_txbot_columns_guard on public.groups;
create trigger groups_txbot_columns_guard
  before update on public.groups
  for each row execute function public.guard_groups_txbot_columns();

-- ---------- 2. scope 约束放开 ----------

-- v31 的 scope check 未命名（自动名见文件头第 2 条）；按
-- 定义文本定位 drop，再以自动名重加两值版。重复跑本文件
-- 时 drop 的是两值版、重加的还是两值版，幂等。
do $$
declare
  v_name text;
begin
  select conname into v_name
    from pg_constraint
   where conrelid = 'public.txbot_pair_sessions'::regclass
     and contype = 'c'
     and pg_get_constraintdef(oid) like '%owner_dm_only%';
  if v_name is not null then
    execute format(
      'alter table public.txbot_pair_sessions drop constraint %I', v_name);
  end if;
  alter table public.txbot_pair_sessions
    add constraint txbot_pair_sessions_scope_check
    check (scope in ('owner_dm_only', 'owner_dm_and_group_mention'));

  select conname into v_name
    from pg_constraint
   where conrelid = 'public.txbot_bindings'::regclass
     and contype = 'c'
     and pg_get_constraintdef(oid) like '%owner_dm_only%';
  if v_name is not null then
    execute format(
      'alter table public.txbot_bindings drop constraint %I', v_name);
  end if;
  alter table public.txbot_bindings
    add constraint txbot_bindings_scope_check
    check (scope in ('owner_dm_only', 'owner_dm_and_group_mention'));
end $$;

-- ---------- 3. 配对建码：p_scope（旧签名先 drop，见文件头） ----------

drop function if exists public.txbot_pair_create(text);

create or replace function public.txbot_pair_create(
  p_device_label text,
  p_scope text default 'owner_dm_and_group_mention'
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_bot uuid := auth.uid();
  v_status text;
  v_owner uuid;
  v_bound_scope text;
  v_code text;
  v_hash text;
  v_sid uuid;
  v_check text;
  v_expires timestamptz := now() + interval '2 minutes';
begin
  if v_bot is null then
    raise exception 'txbot: invalid';
  end if;
  if p_scope is null
     or p_scope not in ('owner_dm_only', 'owner_dm_and_group_mention') then
    raise exception 'txbot: invalid';
  end if;
  select status, owner_id into v_status, v_owner
    from public.txbot_bots
   where bot_id = v_bot
   for update;
  if not found or v_status in ('disabled', 'deleted') then
    raise exception 'txbot: invalid';
  end if;
  if v_owner is not null then
    -- 已绑定：只许为权限变更重新建码（升级/降级都要主人
    -- 重新扫码确认，§172.0）；同 scope 重复建码拒绝。
    select scope into v_bound_scope
      from public.txbot_bindings
     where owner_id = v_owner
       and bot_id = v_bot
       and status in ('active', 'paused');
    if v_bound_scope is not null and v_bound_scope = p_scope then
      raise exception 'txbot: bound_other';
    end if;
  end if;

  update public.txbot_pair_sessions
     set status = 'cancelled'
   where bot_id = v_bot
     and status = 'pending';

  v_code := encode(extensions.gen_random_bytes(32), 'hex');
  v_hash := encode(extensions.digest(v_code, 'sha256'), 'hex');
  v_sid := gen_random_uuid();
  v_check := upper(substr(md5(v_sid::text || v_hash), 1, 6));

  insert into public.txbot_pair_sessions
    (id, bot_id, code_hash, scope, device_label, check_code,
     status, expires_at)
  values
    (v_sid, v_bot, v_hash, p_scope,
     left(coalesce(p_device_label, ''), 80), v_check,
     'pending', v_expires);

  return jsonb_build_object(
    'sid', v_sid,
    'code', v_code,
    'check_code', v_check,
    'scope', p_scope,
    'expires_at', v_expires
  );
end;
$$;
revoke all on function public.txbot_pair_create(text, text) from public, anon;
grant execute on function public.txbot_pair_create(text, text) to authenticated;

-- ---------- 4. 确认绑定：同 Bot 同主人升级不算重复绑定 ----------

create or replace function public.txbot_pair_confirm(p_sid uuid, p_code text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_session public.txbot_pair_sessions%rowtype;
  v_bot public.txbot_bots%rowtype;
  v_profile public.profiles%rowtype;
  v_existing_status text;
  v_new_status text;
begin
  if v_uid is null or p_sid is null then
    raise exception 'txbot: invalid';
  end if;
  perform public.txbot_rate_check(v_uid, p_sid);

  select * into v_session
    from public.txbot_pair_sessions
   where id = p_sid
   for update;
  if not found then
    raise exception 'txbot: invalid';
  end if;
  if v_session.status = 'confirmed' then
    raise exception 'txbot: used';
  end if;
  if v_session.status <> 'pending' then
    raise exception 'txbot: invalid';
  end if;
  if v_session.expires_at < now() then
    update public.txbot_pair_sessions
       set status = 'expired'
     where id = p_sid and status = 'pending';
    raise exception 'txbot: expired';
  end if;
  if encode(extensions.digest(coalesce(p_code, ''), 'sha256'), 'hex')
       <> v_session.code_hash then
    raise exception 'txbot: invalid';
  end if;
  if v_session.bot_id = v_uid then
    raise exception 'txbot: invalid';
  end if;

  select * into v_bot
    from public.txbot_bots
   where bot_id = v_session.bot_id
   for update;
  if not found or v_bot.status in ('disabled', 'deleted') then
    raise exception 'txbot: invalid';
  end if;
  if v_bot.owner_id is not null and v_bot.owner_id <> v_uid then
    raise exception 'txbot: bound_other';
  end if;
  -- §172.0: 我绑的是别的 Bot 才算 already_bound；现绑定
  -- 正是这个 Bot 时这是权限升级确认，放行。
  if exists (
    select 1 from public.txbot_bindings
     where owner_id = v_uid
       and bot_id <> v_session.bot_id
       and status in ('active', 'paused')
  ) then
    raise exception 'txbot: already_bound';
  end if;
  if exists (
    select 1 from public.txbot_bindings
     where bot_id = v_session.bot_id
       and owner_id <> v_uid
       and status in ('active', 'paused')
  ) then
    raise exception 'txbot: bound_other';
  end if;

  -- 升级确认保留暂停：暂停中的绑定不借升级偷偷恢复回复。
  select status into v_existing_status
    from public.txbot_bindings
   where owner_id = v_uid
     and bot_id = v_session.bot_id
     and status in ('active', 'paused');
  v_new_status := case when v_existing_status = 'paused'
                       then 'paused' else 'active' end;

  update public.txbot_pair_sessions
     set status = 'confirmed',
         confirmed_by = v_uid,
         confirmed_at = now()
   where id = p_sid;

  insert into public.txbot_bindings (owner_id, bot_id, scope, status)
  values (v_uid, v_session.bot_id, v_session.scope, v_new_status)
  on conflict (owner_id, bot_id) do update
    set scope = excluded.scope,
        status = excluded.status,
        updated_at = now();

  update public.txbot_bots
     set owner_id = v_uid,
         status = v_new_status,
         updated_at = now()
   where bot_id = v_session.bot_id;

  -- 自动成为好友（两个方向都收敛到 accepted，聊天记录不受影响）。
  insert into public.friendships (requester_id, addressee_id, status)
  values (v_uid, v_session.bot_id, 'accepted')
  on conflict (requester_id, addressee_id) do update
    set status = 'accepted';
  update public.friendships
     set status = 'accepted'
   where requester_id = v_session.bot_id
     and addressee_id = v_uid;

  select * into v_profile
    from public.profiles
   where id = v_session.bot_id;

  return jsonb_build_object(
    'bot_id', v_session.bot_id,
    'username', v_profile.username,
    'display_name', v_profile.display_name,
    'tchat_id', v_profile.tchat_id,
    'avatar_path', v_profile.avatar_path,
    'status', v_new_status,
    'scope', v_session.scope
  );
end;
$$;
revoke all on function public.txbot_pair_confirm(uuid, text) from public, anon;
grant execute on function public.txbot_pair_confirm(uuid, text) to authenticated;

-- ---------- 5. Bot 查自己状态：scope 回真值（v31 写死版 supersede） ----------

create or replace function public.txbot_self_status()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_bot uuid := auth.uid();
  v_status text;
  v_owner uuid;
  v_scope text;
begin
  select status, owner_id into v_status, v_owner
    from public.txbot_bots
   where bot_id = v_bot;
  if not found then
    return jsonb_build_object(
      'status', 'unregistered', 'owner_id', null,
      'scope', 'owner_dm_only');
  end if;
  update public.txbot_bots
     set last_seen_at = now(), updated_at = now()
   where bot_id = v_bot and status in ('active', 'paused');
  -- §172.4: 桥以这里的 scope 为准 fail-closed——含群 scope
  -- 才回群。无现绑定（pending/已解绑）回最窄的
  -- owner_dm_only，绝不凭空给群权限。
  select scope into v_scope
    from public.txbot_bindings
   where bot_id = v_bot
     and status in ('active', 'paused');
  return jsonb_build_object(
    'status', v_status, 'owner_id', v_owner,
    'scope', coalesce(v_scope, 'owner_dm_only'));
end;
$$;
revoke all on function public.txbot_self_status() from public, anon;
grant execute on function public.txbot_self_status() to authenticated;

-- ---------- 6. 群主开关与入群硬校验 ----------

-- 仅群主可改（管理员不可，否决权归群主，§172.1）。
create or replace function public.group_set_bot_join_blocked(
  p_group_id uuid,
  p_blocked boolean
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not exists (
    select 1 from public.groups
     where id = p_group_id and owner_id = auth.uid()
  ) then
    raise exception 'only the group owner can set bot join blocked';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  update public.groups
     set bot_join_blocked = coalesce(p_blocked, false)
   where id = p_group_id;
end;
$$;
revoke all on function public.group_set_bot_join_blocked(uuid, boolean)
  from public, anon;
grant execute on function public.group_set_bot_join_blocked(uuid, boolean)
  to authenticated;

-- 入群硬校验：被禁群拉不进已登记 Bot，全部入群路共用
-- 这一道（直邀 / 邀请链接审批 / 建群带人）。
create or replace function public.guard_group_members_txbot_join()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if exists (
       select 1 from public.groups
        where id = new.group_id and bot_join_blocked
     )
     and exists (
       select 1 from public.txbot_bots
        where bot_id = new.user_id and status <> 'deleted'
     )
  then
    raise exception 'txbot: bot_join_blocked';
  end if;
  return new;
end;
$$;

drop trigger if exists group_members_txbot_join_guard
  on public.group_members;
create trigger group_members_txbot_join_guard
  before insert on public.group_members
  for each row execute function public.guard_group_members_txbot_join();

-- ---------- 7. 解绑/删除：踢出所有群＋标记待轮换 ----------

-- 解绑：撤销 binding，Bot 回 pending 清 owner，待确认会话
-- 作废；§172.2 同事务删 Bot 的成员/密钥行、受影响群置
-- key_rotation_pending（轮换由剩余成员客户端做）。聊天
-- 记录与好友关系保留；重新绑定须重新扫码。
create or replace function public.txbot_unbind()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bot uuid;
  v_group_ids uuid[] := '{}';
  v_groups_removed int := 0;
begin
  update public.txbot_bindings
     set status = 'revoked', updated_at = now()
   where owner_id = v_uid
     and status in ('active', 'paused')
  returning bot_id into v_bot;
  if v_bot is null then
    raise exception 'txbot: not_owner';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  with removed as (
    delete from public.group_members
     where user_id = v_bot
    returning group_id
  )
  select coalesce(array_agg(group_id), array[]::uuid[])
    into v_group_ids
    from removed;
  update public.groups
     set key_rotation_pending = true
   where id = any (v_group_ids);
  v_groups_removed := coalesce(array_length(v_group_ids, 1), 0);
  delete from public.group_keys where user_id = v_bot;
  update public.txbot_bots
     set owner_id = null, status = 'pending', updated_at = now()
   where bot_id = v_bot;
  update public.txbot_pair_sessions
     set status = 'cancelled'
   where bot_id = v_bot
     and status = 'pending';
  return jsonb_build_object(
    'status', 'revoked', 'bot_id', v_bot,
    'groups_removed', v_groups_removed);
end;
$$;
revoke all on function public.txbot_unbind() from public, anon;
grant execute on function public.txbot_unbind() to authenticated;

-- 删除 Bot：撤销 binding，注册表标 deleted 清 owner，待
-- 确认会话作废；§172.2 同事务踢群＋标记待轮换。不可
-- 恢复（App 内二次确认）。Bot 的 profiles 行与聊天记录
-- 保留，桥本地加密状态由桥提示用户删除。
create or replace function public.txbot_delete()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bot uuid;
  v_group_ids uuid[] := '{}';
  v_groups_removed int := 0;
begin
  update public.txbot_bindings
     set status = 'revoked', updated_at = now()
   where owner_id = v_uid
     and status in ('active', 'paused')
  returning bot_id into v_bot;
  if v_bot is null then
    raise exception 'txbot: not_owner';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  with removed as (
    delete from public.group_members
     where user_id = v_bot
    returning group_id
  )
  select coalesce(array_agg(group_id), array[]::uuid[])
    into v_group_ids
    from removed;
  update public.groups
     set key_rotation_pending = true
   where id = any (v_group_ids);
  v_groups_removed := coalesce(array_length(v_group_ids, 1), 0);
  delete from public.group_keys where user_id = v_bot;
  update public.txbot_bots
     set owner_id = null, status = 'deleted', updated_at = now()
   where bot_id = v_bot;
  update public.txbot_pair_sessions
     set status = 'cancelled'
   where bot_id = v_bot
     and status = 'pending';
  return jsonb_build_object(
    'status', 'deleted', 'bot_id', v_bot,
    'groups_removed', v_groups_removed);
end;
$$;
revoke all on function public.txbot_delete() from public, anon;
grant execute on function public.txbot_delete() to authenticated;

-- 群主/管理员轮换成功后清标记（§172.2）。普通成员不可；
-- 标记没清掉下次进群会再轮换一版，安全但费一版密钥，
-- 所以客户端轮换成功必须调这个。
create or replace function public.group_clear_rotation_pending(
  p_group_id uuid
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if public.group_member_role(p_group_id, auth.uid())
       not in ('owner', 'admin') then
    raise exception 'only owner or admin can clear rotation pending';
  end if;
  perform set_config('tuxun.admin_op', 'on', true);
  update public.groups
     set key_rotation_pending = false
   where id = p_group_id;
end;
$$;
revoke all on function public.group_clear_rotation_pending(uuid)
  from public, anon;
grant execute on function public.group_clear_rotation_pending(uuid)
  to authenticated;

-- ---------- 8. Bot 标记查询（只回布尔 / id 列表） ----------

-- 是不是已登记 Bot（未 deleted）。只回布尔，不露主人，
-- 供邀请者发入群知情系统行前确认（§172.3）。
create or replace function public.txbot_is_bot(p_user_id uuid)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.txbot_bots
     where bot_id = p_user_id and status <> 'deleted'
  );
$$;
revoke all on function public.txbot_is_bot(uuid) from public, anon;
grant execute on function public.txbot_is_bot(uuid) to authenticated;

-- 本群 Bot 成员 id 列表（成员列表机器人标记，§172.3）。
-- 非成员回空数组，不泄露名单。
create or replace function public.txbot_group_bots(p_group_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
stable
as $$
begin
  if not public.is_group_member(p_group_id) then
    return '[]'::jsonb;
  end if;
  return coalesce(
    (select jsonb_agg(gm.user_id)
       from public.group_members gm
       join public.txbot_bots b on b.bot_id = gm.user_id
      where gm.group_id = p_group_id
        and b.status <> 'deleted'),
    '[]'::jsonb);
end;
$$;
revoke all on function public.txbot_group_bots(uuid) from public, anon;
grant execute on function public.txbot_group_bots(uuid) to authenticated;

-- ---------- 9. 验证（跑完后在后台逐条执行，不要只看存在） ----------
--
-- groups 两列在位且非空默认 false：
-- select column_name, data_type, is_nullable, column_default
--   from information_schema.columns
--  where table_schema = 'public' and table_name = 'groups'
--    and column_name in ('bot_join_blocked', 'key_rotation_pending');
-- 期望：两行，boolean / NO / false。
--
-- scope 约束两值版：
-- select conname, pg_get_constraintdef(oid)
--   from pg_constraint
--  where conname in ('txbot_pair_sessions_scope_check',
--                    'txbot_bindings_scope_check');
-- 期望：两行，定义都含 owner_dm_only 与
-- owner_dm_and_group_mention。
--
-- pair_create 只剩一个签名（旧 (text) 已 drop，无重载歧义）：
-- select proname, pg_get_function_identity_arguments(oid), prosecdef
--   from pg_proc
--  where pronamespace = 'public'::regnamespace
--    and proname in ('txbot_pair_create', 'txbot_pair_confirm',
--                    'txbot_self_status', 'txbot_unbind',
--                    'txbot_delete', 'txbot_is_bot',
--                    'txbot_group_bots',
--                    'group_set_bot_join_blocked',
--                    'group_clear_rotation_pending',
--                    'guard_groups_txbot_columns',
--                    'guard_group_members_txbot_join')
--  order by proname;
-- 期望：txbot_pair_create 只有一行、参数
-- (p_device_label text, p_scope text)，其余各一行，
-- prosecdef 全 true。
--
-- 两个触发器在位：
-- select trigger_name, event_object_table, action_timing
--   from information_schema.triggers
--  where trigger_name in ('groups_txbot_columns_guard',
--                         'group_members_txbot_join_guard');
-- 期望：两行，BEFORE UPDATE on groups /
-- BEFORE INSERT on group_members。
--
-- 函数授权（anon 全 false、authenticated 全 true）：
-- select has_function_privilege('anon', 'public.txbot_pair_create(text, text)', 'execute') as anon_create,
--        has_function_privilege('authenticated', 'public.txbot_pair_create(text, text)', 'execute') as auth_create,
--        has_function_privilege('anon', 'public.txbot_pair_confirm(uuid, text)', 'execute') as anon_confirm,
--        has_function_privilege('authenticated', 'public.txbot_pair_confirm(uuid, text)', 'execute') as auth_confirm,
--        has_function_privilege('anon', 'public.txbot_self_status()', 'execute') as anon_self,
--        has_function_privilege('authenticated', 'public.txbot_self_status()', 'execute') as auth_self,
--        has_function_privilege('anon', 'public.txbot_unbind()', 'execute') as anon_unbind,
--        has_function_privilege('authenticated', 'public.txbot_unbind()', 'execute') as auth_unbind,
--        has_function_privilege('anon', 'public.txbot_delete()', 'execute') as anon_delete,
--        has_function_privilege('authenticated', 'public.txbot_delete()', 'execute') as auth_delete,
--        has_function_privilege('anon', 'public.group_set_bot_join_blocked(uuid, boolean)', 'execute') as anon_block,
--        has_function_privilege('authenticated', 'public.group_set_bot_join_blocked(uuid, boolean)', 'execute') as auth_block,
--        has_function_privilege('anon', 'public.group_clear_rotation_pending(uuid)', 'execute') as anon_clear,
--        has_function_privilege('authenticated', 'public.group_clear_rotation_pending(uuid)', 'execute') as auth_clear,
--        has_function_privilege('anon', 'public.txbot_is_bot(uuid)', 'execute') as anon_isbot,
--        has_function_privilege('authenticated', 'public.txbot_is_bot(uuid)', 'execute') as auth_isbot,
--        has_function_privilege('anon', 'public.txbot_group_bots(uuid)', 'execute') as anon_groupbots,
--        has_function_privilege('authenticated', 'public.txbot_group_bots(uuid)', 'execute') as auth_groupbots;
-- 期望：anon_* 全 false，auth_* 全 true。
--
-- groups 新列的列级权限（select 走既有表级授权应为 true；
-- update 表级授权历史上有、列级查也会 true——真正的屏障
-- 是 groups_txbot_columns_guard 触发器，不是授权，实调
-- 直写应被 raise 'txbot: protected group column'）：
-- select has_column_privilege('authenticated', 'public.groups', 'bot_join_blocked', 'select') as blocked_sel,
--        has_column_privilege('authenticated', 'public.groups', 'key_rotation_pending', 'select') as pending_sel;
-- 期望：两 true。
--
-- 以 authenticated 角色实调（存在 ≠ 可调，v15/v27 教训）：
-- 群主在群管理拨「禁止 AI 机器人入群」应成功、管理员拨
-- 应被拒；开着时拉 Bot 进群（直邀/链接审批）应被拒且
-- App 文案诚实、关掉可拉；Bot 入群系统行与成员机器人
-- 标记在位；旧 owner_dm_only 绑定不回群、重扫升级确认
-- 页显示群 @ 权限、确认后回群；解绑后 Bot 自动出所有
-- 群，群主/管理员进群触发密钥轮换新版本、标记被清，
-- 旧钥解不开新消息。
--
-- 扩展函数调用在 pinned search_path 下可调（v27 的 42883 教训）：
-- select encode(extensions.gen_random_bytes(32), 'hex');
-- 期望：返回 64 位小写十六进制串。
-- select encode(extensions.digest('probe', 'sha256'), 'hex');
-- 期望：返回 64 位小写十六进制串。

-- §173.2 跨主题对账（v2.3.109 补注释）：group_join_requests
-- 的 realtime 发布由 schema-v24 §3 负责（DO 守卫幂等 alter
-- publication），不在本文件建。跑完 v32 后顺手核这一条，
-- 确认入群申请实时推送的发布真在位（仓内只能证明脚本写了，
-- 线上是否真跑过只能后台查）：
-- select 1 from pg_publication_tables
--  where pubname = 'supabase_realtime'
--    and schemaname = 'public'
--    and tablename = 'group_join_requests';
-- 期望：返回 1 行。0 行则重跑 schema-v24 §3 那段 DO 块；
-- 在此之前 App 靠邀请审核页 20 秒轮询＋管理页 30 秒轻轮询
-- 自愈，不会永久 stale。
