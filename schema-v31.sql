-- TuxunChat schema v31 —— TXBot 扫码配对与绑定（设计卡 §170＋§171）
--
-- 顺序（写死）：本文件排在 schema-v30 之后跑。v30 尚未运行，
-- 跑后台时先跑 v30（商家鉴权版，md5 以 CHECKPOINT 为准）、
-- 设好商家密钥哈希，再跑本文件。v31 不依赖 v30 的表，但
-- 编号顺序不许乱，免得日后对账对不上。
--
-- 定位（站长 2026-12-20 亲定）：TXBot 不是注册自带机器人，
-- 每人绑定自己的 AI。Bot 是独立账号，只归主人所有，不以
-- 主人身份登录、不冒充主人。第一阶段一人最多绑 1 个 Bot，
-- 权限只有 owner_dm_only（仅回复主人私聊）；群 @ 是第三
-- 阶段（群主禁 Bot 入群开关＋解绑踢群轮换群密钥为其前置，
-- 本文件不做群）。
--
-- 本文件一次到位：
--   1) 四张表：txbot_bots（Bot 注册表：bot_id 引 profiles、
--      owner_id、状态 pending/active/paused/disabled/deleted、
--      last_seen_at；部分唯一索引保一个主人最多一个
--      active/paused Bot）/ txbot_pair_sessions（配对会话：
--      只存配对码 SHA-256 哈希、scope、device_label 自述、
--      校验码、2 分钟过期、单次消费；同 Bot 新码作废旧
--      pending）/ txbot_bindings（绑定关系：部分唯一索引保
--      一主人一 active/paused binding、一 Bot 一主人）/
--      txbot_pair_attempts（preview/confirm 限流计数，
--      粒度 (uid, sid)，§169.5）。
--   2) RLS：四表全开，authenticated／anon 零直写（SELECT 也
--      全关——客户端只走 RPC），和 v19/v30 一个口径。
--   3) RPC：txbot_pair_create（Bot 身份建配对会话，桥调用；
--      只认已登记在 txbot_bots 的 Bot，明文码只回这一次，
--      库里只存哈希）/ txbot_pair_preview（主人扫码预览，
--      不消费，返回 Bot 资料/公钥/校验码/scope/device_label
--      自述/过期时间，确认页信息全来自这里）/
--      txbot_pair_confirm（原子：行锁＋哈希比对＋未过期＋
--      pending＋主人未绑其他 Bot＋Bot 未绑他人 → 消费、
--      写 binding、自动建 accepted 好友关系）/
--      txbot_status（主人查自己 Bot 状态与心跳）/
--      txbot_pause / txbot_resume / txbot_unbind /
--      txbot_delete（主人操作；unbind 撤销 binding、Bot 回
--      pending 清 owner，聊天记录与好友关系保留；delete 标
--      deleted 并撤销 binding，不可恢复）/
--      txbot_heartbeat（Bot 身份上报在线）/
--      txbot_pair_poll（Bot 查配对结果，桥调用）/
--      txbot_register_bot（Bot 自登记进注册表，§171 桥阶段补）/
--      txbot_self_status（Bot 查自己状态/主人，桥每轮复查）。
--      内部 helper txbot_rate_check 不授任何人。
--   4) 错误词统一 `txbot: <word>`：expired / used / invalid /
--      already_bound / bound_other / rate_limited /
--      not_owner。客户端按词映射诚实文案，绝不把权限错误
--      伪装成网络错误。
--
-- 边界（老实话）：Bot 账号由 ZIP 里的桥以普通注册流程创建
-- （合成邮箱＋profiles 行），再调 txbot_register_bot 自登记为
-- pending；pending Bot 无任何权限，必须主人扫码确认才绑定，
-- 防滥用靠一主人一 Bot＋配对确认，不靠登记门槛。create 只认
-- 已登记 Bot，未登记调用一律 invalid。
-- device_label 是桥自填的不可信自述，确认页必须标「设备
-- 自述，未经验证」，不得当可信身份依据（§169.5）。
-- 配对码高熵（32 字节）、2 分钟过期、单次消费、哈希存储；
-- 二维码里只有会话指针＋一次性码，没有密码/私钥/token。
--
-- 授权照 v15 教训同批带齐：函数 execute 逐个授 authenticated、
-- revoke public / anon；表对 authenticated／anon 的 SELECT／
-- INSERT／UPDATE／DELETE 全 false（故意——不给直写，验证项
-- 和别的表相反，文件里写明，免得日后有人当漏授「修」掉）。
-- txbot_rate_check 故意不授 authenticated（服务器专用）。
--
-- 本文件只写不跑：跑后台是站长在 Supabase 后台粘贴执行的事
-- （或点头由助理跑）。v31 跑完之前，客户端 TXBot 页与确认
-- 页遇到 RPC_MISSING 会明说「服务器还差一步」，绝不假装能绑。

-- ---------- 1. Bot 注册表 ----------

create table if not exists public.txbot_bots (
  bot_id uuid primary key references public.profiles (id) on delete cascade,
  owner_id uuid references public.profiles (id) on delete set null,
  status text not null default 'pending'
    check (status in ('pending', 'active', 'paused', 'disabled', 'deleted')),
  last_seen_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- 一个主人最多一个 active/paused Bot（第一阶段口径）。
create unique index if not exists txbot_bots_one_per_owner_idx
  on public.txbot_bots (owner_id)
  where owner_id is not null and status in ('active', 'paused');

alter table public.txbot_bots enable row level security;
revoke all on table public.txbot_bots from public, anon, authenticated;

-- ---------- 2. 配对会话 ----------

create table if not exists public.txbot_pair_sessions (
  id uuid primary key default gen_random_uuid(),
  bot_id uuid not null references public.txbot_bots (bot_id) on delete cascade,
  -- 只存 SHA-256 哈希（小写十六进制），明文码只在 create
  -- 的返回值里出现一次，库里永远没有明文。
  code_hash text not null,
  scope text not null default 'owner_dm_only'
    check (scope in ('owner_dm_only')),
  -- 桥自填的设备名：不可信自述，确认页必须标未验证。
  device_label text not null default '',
  -- 桥端与确认页同时显示的短校验码，防二维码被替换钓鱼。
  check_code text not null,
  status text not null default 'pending'
    check (status in ('pending', 'confirmed', 'expired', 'cancelled')),
  expires_at timestamptz not null,
  confirmed_by uuid references public.profiles (id) on delete set null,
  confirmed_at timestamptz,
  created_at timestamptz not null default now()
);

create index if not exists txbot_pair_sessions_bot_idx
  on public.txbot_pair_sessions (bot_id, status);

alter table public.txbot_pair_sessions enable row level security;
revoke all on table public.txbot_pair_sessions from public, anon, authenticated;

-- ---------- 3. 绑定关系 ----------

create table if not exists public.txbot_bindings (
  owner_id uuid not null references public.profiles (id) on delete cascade,
  bot_id uuid not null references public.txbot_bots (bot_id) on delete cascade,
  scope text not null default 'owner_dm_only'
    check (scope in ('owner_dm_only')),
  status text not null default 'active'
    check (status in ('active', 'paused', 'revoked')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (owner_id, bot_id)
);

-- 一主人一 active/paused binding、一 Bot 一主人。
create unique index if not exists txbot_bindings_one_per_owner_idx
  on public.txbot_bindings (owner_id)
  where status in ('active', 'paused');
create unique index if not exists txbot_bindings_one_per_bot_idx
  on public.txbot_bindings (bot_id)
  where status in ('active', 'paused');

alter table public.txbot_bindings enable row level security;
revoke all on table public.txbot_bindings from public, anon, authenticated;

-- ---------- 4. 配对限流计数 ----------

create table if not exists public.txbot_pair_attempts (
  uid uuid not null,
  sid uuid not null,
  created_at timestamptz not null default now()
);

create index if not exists txbot_pair_attempts_idx
  on public.txbot_pair_attempts (uid, sid, created_at);

alter table public.txbot_pair_attempts enable row level security;
revoke all on table public.txbot_pair_attempts from public, anon, authenticated;

-- ---------- 5. RPC ----------

-- 内部 helper：preview/confirm 限流，粒度 (uid, sid)，
-- 1 分钟内超过 10 次拒绝（§169.5，防单账号对单会话爆破）。
-- 服务器专用，不授任何人。
create or replace function public.txbot_rate_check(p_uid uuid, p_sid uuid)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count int;
begin
  insert into public.txbot_pair_attempts (uid, sid) values (p_uid, p_sid);
  -- 顺手清一天前的计数，表不无限长。
  delete from public.txbot_pair_attempts
   where created_at < now() - interval '1 day';
  select count(*) into v_count
    from public.txbot_pair_attempts
   where uid = p_uid
     and sid = p_sid
     and created_at > now() - interval '1 minute';
  if v_count > 10 then
    raise exception 'txbot: rate_limited';
  end if;
end;
$$;
revoke all on function public.txbot_rate_check(uuid, uuid) from public, anon;

-- Bot 身份建配对会话（桥调用）。只认已登记、未删除/禁用、
-- 未绑他人的 Bot；同 Bot 旧 pending 会话一律作废。明文码
-- 只回这一次，库里只存哈希；2 分钟过期。
create or replace function public.txbot_pair_create(p_device_label text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_bot uuid := auth.uid();
  v_status text;
  v_owner uuid;
  v_code text;
  v_hash text;
  v_sid uuid;
  v_check text;
  v_expires timestamptz := now() + interval '2 minutes';
begin
  if v_bot is null then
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
    raise exception 'txbot: bound_other';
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
    (v_sid, v_bot, v_hash, 'owner_dm_only',
     left(coalesce(p_device_label, ''), 80), v_check,
     'pending', v_expires);

  return jsonb_build_object(
    'sid', v_sid,
    'code', v_code,
    'check_code', v_check,
    'scope', 'owner_dm_only',
    'expires_at', v_expires
  );
end;
$$;
revoke all on function public.txbot_pair_create(text) from public, anon;
grant execute on function public.txbot_pair_create(text) to authenticated;

-- 主人扫码预览：不消费配对码。确认页显示的 Bot 身份、公钥、
-- 校验码、scope、device_label 自述、过期时间全来自这里，
-- 二维码里什么都不算数。
create or replace function public.txbot_pair_preview(p_sid uuid, p_code text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_session public.txbot_pair_sessions%rowtype;
  v_profile public.profiles%rowtype;
begin
  if v_uid is null or p_sid is null then
    raise exception 'txbot: invalid';
  end if;
  perform public.txbot_rate_check(v_uid, p_sid);

  select * into v_session
    from public.txbot_pair_sessions
   where id = p_sid;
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

  select * into v_profile
    from public.profiles
   where id = v_session.bot_id;
  if not found then
    raise exception 'txbot: invalid';
  end if;

  return jsonb_build_object(
    'bot_id', v_session.bot_id,
    'username', v_profile.username,
    'display_name', v_profile.display_name,
    'tchat_id', v_profile.tchat_id,
    'avatar_path', v_profile.avatar_path,
    'public_key', v_profile.public_key,
    'device_label', v_session.device_label,
    'scope', v_session.scope,
    'check_code', v_session.check_code,
    'expires_at', v_session.expires_at
  );
end;
$$;
revoke all on function public.txbot_pair_preview(uuid, text) from public, anon;
grant execute on function public.txbot_pair_preview(uuid, text) to authenticated;

-- 主人确认绑定：原子消费。行锁＋哈希比对＋未过期＋pending＋
-- 主人未绑其他 Bot＋Bot 未绑他人，全部过才写 binding、
-- 更新 bots、自动建 accepted 好友关系。重放同一码 → used。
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
  if exists (
    select 1 from public.txbot_bindings
     where owner_id = v_uid
       and status in ('active', 'paused')
  ) then
    raise exception 'txbot: already_bound';
  end if;
  if exists (
    select 1 from public.txbot_bindings
     where bot_id = v_session.bot_id
       and status in ('active', 'paused')
  ) then
    raise exception 'txbot: bound_other';
  end if;

  update public.txbot_pair_sessions
     set status = 'confirmed',
         confirmed_by = v_uid,
         confirmed_at = now()
   where id = p_sid;

  insert into public.txbot_bindings (owner_id, bot_id, scope, status)
  values (v_uid, v_session.bot_id, v_session.scope, 'active')
  on conflict (owner_id, bot_id) do update
    set scope = excluded.scope,
        status = 'active',
        updated_at = now();

  update public.txbot_bots
     set owner_id = v_uid,
         status = 'active',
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
    'status', 'active',
    'scope', v_session.scope
  );
end;
$$;
revoke all on function public.txbot_pair_confirm(uuid, text) from public, anon;
grant execute on function public.txbot_pair_confirm(uuid, text) to authenticated;

-- 主人查自己 Bot 的绑定状态与心跳。未绑定是正常答案。
create or replace function public.txbot_status()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row record;
begin
  if v_uid is null then
    raise exception 'txbot: invalid';
  end if;
  select b.bot_id, b.scope, b.status, b.created_at as bound_at,
         bot.last_seen_at,
         p.username, p.display_name, p.tchat_id, p.avatar_path
    into v_row
    from public.txbot_bindings b
    join public.txbot_bots bot on bot.bot_id = b.bot_id
    join public.profiles p on p.id = b.bot_id
   where b.owner_id = v_uid
     and b.status in ('active', 'paused');
  if not found then
    return jsonb_build_object('bound', false);
  end if;
  return jsonb_build_object(
    'bound', true,
    'bot_id', v_row.bot_id,
    'username', v_row.username,
    'display_name', v_row.display_name,
    'tchat_id', v_row.tchat_id,
    'avatar_path', v_row.avatar_path,
    'status', v_row.status,
    'scope', v_row.scope,
    'last_seen_at', v_row.last_seen_at,
    'bound_at', v_row.bound_at
  );
end;
$$;
revoke all on function public.txbot_status() from public, anon;
grant execute on function public.txbot_status() to authenticated;

-- 暂停回复：绑定保留，桥停读停回（桥每轮复查 binding 状态）。
create or replace function public.txbot_pause()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bot uuid;
begin
  update public.txbot_bindings
     set status = 'paused', updated_at = now()
   where owner_id = v_uid
     and status in ('active', 'paused')
  returning bot_id into v_bot;
  if v_bot is null then
    raise exception 'txbot: not_owner';
  end if;
  update public.txbot_bots
     set status = 'paused', updated_at = now()
   where bot_id = v_bot;
  return jsonb_build_object('status', 'paused', 'bot_id', v_bot);
end;
$$;
revoke all on function public.txbot_pause() from public, anon;
grant execute on function public.txbot_pause() to authenticated;

-- 恢复回复。
create or replace function public.txbot_resume()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bot uuid;
begin
  update public.txbot_bindings
     set status = 'active', updated_at = now()
   where owner_id = v_uid
     and status in ('active', 'paused')
  returning bot_id into v_bot;
  if v_bot is null then
    raise exception 'txbot: not_owner';
  end if;
  update public.txbot_bots
     set status = 'active', updated_at = now()
   where bot_id = v_bot;
  return jsonb_build_object('status', 'active', 'bot_id', v_bot);
end;
$$;
revoke all on function public.txbot_resume() from public, anon;
grant execute on function public.txbot_resume() to authenticated;

-- 解绑：撤销 binding，Bot 回 pending 清 owner，待确认会话
-- 一并作废。聊天记录与好友关系保留；重新绑定须重新扫码。
-- 群阶段前置（§169.5）：解绑服务端踢 Bot 出所有群＋轮换
-- 群密钥，群 @ 阶段实施时在本函数内补，本版无群可踢。
create or replace function public.txbot_unbind()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bot uuid;
begin
  update public.txbot_bindings
     set status = 'revoked', updated_at = now()
   where owner_id = v_uid
     and status in ('active', 'paused')
  returning bot_id into v_bot;
  if v_bot is null then
    raise exception 'txbot: not_owner';
  end if;
  update public.txbot_bots
     set owner_id = null, status = 'pending', updated_at = now()
   where bot_id = v_bot;
  update public.txbot_pair_sessions
     set status = 'cancelled'
   where bot_id = v_bot
     and status = 'pending';
  return jsonb_build_object('status', 'revoked', 'bot_id', v_bot);
end;
$$;
revoke all on function public.txbot_unbind() from public, anon;
grant execute on function public.txbot_unbind() to authenticated;

-- 删除 Bot：撤销 binding，注册表标 deleted 清 owner，待确认
-- 会话作废。不可恢复（App 内二次确认）。Bot 的 profiles 行
-- 与聊天记录保留，桥本地加密状态由桥提示用户删除。
create or replace function public.txbot_delete()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bot uuid;
begin
  update public.txbot_bindings
     set status = 'revoked', updated_at = now()
   where owner_id = v_uid
     and status in ('active', 'paused')
  returning bot_id into v_bot;
  if v_bot is null then
    raise exception 'txbot: not_owner';
  end if;
  update public.txbot_bots
     set owner_id = null, status = 'deleted', updated_at = now()
   where bot_id = v_bot;
  update public.txbot_pair_sessions
     set status = 'cancelled'
   where bot_id = v_bot
     and status = 'pending';
  return jsonb_build_object('status', 'deleted', 'bot_id', v_bot);
end;
$$;
revoke all on function public.txbot_delete() from public, anon;
grant execute on function public.txbot_delete() to authenticated;

-- Bot 身份上报在线心跳（桥调用）。
create or replace function public.txbot_heartbeat()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_bot uuid := auth.uid();
begin
  update public.txbot_bots
     set last_seen_at = now(), updated_at = now()
   where bot_id = v_bot
     and status in ('active', 'paused');
  if not found then
    raise exception 'txbot: not_owner';
  end if;
  return jsonb_build_object('ok', true);
end;
$$;
revoke all on function public.txbot_heartbeat() from public, anon;
grant execute on function public.txbot_heartbeat() to authenticated;

-- Bot 查配对结果（桥调用）：只能查自己的会话。
create or replace function public.txbot_pair_poll(p_sid uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_bot uuid := auth.uid();
  v_session public.txbot_pair_sessions%rowtype;
begin
  select * into v_session
    from public.txbot_pair_sessions
   where id = p_sid
     and bot_id = v_bot;
  if not found then
    raise exception 'txbot: invalid';
  end if;
  if v_session.status = 'pending' and v_session.expires_at < now() then
    update public.txbot_pair_sessions
       set status = 'expired'
     where id = p_sid and status = 'pending';
    v_session.status := 'expired';
  end if;
  return jsonb_build_object(
    'status', v_session.status,
    'owner_id', v_session.confirmed_by,
    'scope', v_session.scope,
    'expires_at', v_session.expires_at
  );
end;
$$;
revoke all on function public.txbot_pair_poll(uuid) from public, anon;
grant execute on function public.txbot_pair_poll(uuid) to authenticated;

-- Bot 自登记（桥调用，§171）：profiles 行须已存在；幂等，
-- 已登记返回现有状态；deleted 拒绝。pending 无权限，绑定
-- 必须主人扫码确认。
create or replace function public.txbot_register_bot()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_bot uuid := auth.uid();
  v_status text;
  v_owner uuid;
begin
  if v_bot is null or not exists (
    select 1 from public.profiles where id = v_bot
  ) then
    raise exception 'txbot: invalid';
  end if;
  insert into public.txbot_bots (bot_id, status)
  values (v_bot, 'pending')
  on conflict (bot_id) do nothing;
  select status, owner_id into v_status, v_owner
    from public.txbot_bots
   where bot_id = v_bot;
  if v_status = 'deleted' then
    raise exception 'txbot: invalid';
  end if;
  return jsonb_build_object(
    'bot_id', v_bot, 'status', v_status, 'owner_id', v_owner);
end;
$$;
revoke all on function public.txbot_register_bot() from public, anon;
grant execute on function public.txbot_register_bot() to authenticated;

-- Bot 查自己状态（桥每轮复查，§171）：暂停/解绑/删除后桥
-- 立即停回，靠这个返回值，不靠桥自觉。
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
  return jsonb_build_object(
    'status', v_status, 'owner_id', v_owner,
    'scope', 'owner_dm_only');
end;
$$;
revoke all on function public.txbot_self_status() from public, anon;
grant execute on function public.txbot_self_status() to authenticated;

-- ---------- 6. 验证（跑完后在后台逐条执行，不要只看存在） ----------
--
-- 十二个函数全是 security definer：
-- select proname, prosecdef from pg_proc
--  where proname like 'txbot\_%'
--    and pronamespace = 'public'::regnamespace
--  order by proname;
-- 期望：十二行（rate_check 在内），prosecdef 全 true。
--
-- 函数授权（rate_check 两边 false，其余 anon false、auth true）：
-- select has_function_privilege('anon', 'public.txbot_pair_create(text)', 'execute') as anon_create,
--        has_function_privilege('authenticated', 'public.txbot_pair_create(text)', 'execute') as auth_create,
--        has_function_privilege('anon', 'public.txbot_pair_preview(uuid, text)', 'execute') as anon_preview,
--        has_function_privilege('authenticated', 'public.txbot_pair_preview(uuid, text)', 'execute') as auth_preview,
--        has_function_privilege('anon', 'public.txbot_pair_confirm(uuid, text)', 'execute') as anon_confirm,
--        has_function_privilege('authenticated', 'public.txbot_pair_confirm(uuid, text)', 'execute') as auth_confirm,
--        has_function_privilege('anon', 'public.txbot_status()', 'execute') as anon_status,
--        has_function_privilege('authenticated', 'public.txbot_status()', 'execute') as auth_status,
--        has_function_privilege('anon', 'public.txbot_pause()', 'execute') as anon_pause,
--        has_function_privilege('authenticated', 'public.txbot_pause()', 'execute') as auth_pause,
--        has_function_privilege('anon', 'public.txbot_resume()', 'execute') as anon_resume,
--        has_function_privilege('authenticated', 'public.txbot_resume()', 'execute') as auth_resume,
--        has_function_privilege('anon', 'public.txbot_unbind()', 'execute') as anon_unbind,
--        has_function_privilege('authenticated', 'public.txbot_unbind()', 'execute') as auth_unbind,
--        has_function_privilege('anon', 'public.txbot_delete()', 'execute') as anon_delete,
--        has_function_privilege('authenticated', 'public.txbot_delete()', 'execute') as auth_delete,
--        has_function_privilege('anon', 'public.txbot_heartbeat()', 'execute') as anon_heartbeat,
--        has_function_privilege('authenticated', 'public.txbot_heartbeat()', 'execute') as auth_heartbeat,
--        has_function_privilege('anon', 'public.txbot_pair_poll(uuid)', 'execute') as anon_poll,
--        has_function_privilege('authenticated', 'public.txbot_pair_poll(uuid)', 'execute') as auth_poll,
--        has_function_privilege('anon', 'public.txbot_register_bot()', 'execute') as anon_register,
--        has_function_privilege('authenticated', 'public.txbot_register_bot()', 'execute') as auth_register,
--        has_function_privilege('anon', 'public.txbot_self_status()', 'execute') as anon_self,
--        has_function_privilege('authenticated', 'public.txbot_self_status()', 'execute') as auth_self,
--        has_function_privilege('anon', 'public.txbot_rate_check(uuid, uuid)', 'execute') as anon_rate,
--        has_function_privilege('authenticated', 'public.txbot_rate_check(uuid, uuid)', 'execute') as auth_rate;
-- 期望：anon_* 全 false；auth_* 除 auth_rate 外全 true；auth_rate false。
--
-- 四张表对 authenticated／anon 的直写权限（故意全 false）：
-- select has_table_privilege('authenticated', 'public.txbot_bots', 'select') as bots_sel,
--        has_table_privilege('authenticated', 'public.txbot_bots', 'insert') as bots_ins,
--        has_table_privilege('authenticated', 'public.txbot_pair_sessions', 'select') as sess_sel,
--        has_table_privilege('authenticated', 'public.txbot_pair_sessions', 'update') as sess_upd,
--        has_table_privilege('authenticated', 'public.txbot_bindings', 'select') as bind_sel,
--        has_table_privilege('authenticated', 'public.txbot_bindings', 'delete') as bind_del,
--        has_table_privilege('authenticated', 'public.txbot_pair_attempts', 'select') as att_sel,
--        has_table_privilege('anon', 'public.txbot_bots', 'select') as anon_bots_sel;
-- 期望：全 false。
--
-- 以 authenticated 角色实调（存在 ≠ 可调，v15/v27 教训）：
-- 在 App 里打开发现 → TXBot，状态卡应显示「还没有绑定」
-- （不是「服务器还差一步」）；扫一张桥生成的真码，确认页
-- 信息全来自 preview；确认后 binding 落库、好友关系
-- accepted；过期码/重放码/伪造码/已绑再扫全部拒绝且不绑定；
-- 暂停/恢复/解绑后状态立即变化。
--
-- 扩展函数调用在 pinned search_path 下可调（v27 的 42883 教训）：
-- select encode(extensions.gen_random_bytes(32), 'hex');
-- 期望：返回 64 位小写十六进制串。
-- select encode(extensions.digest('probe', 'sha256'), 'hex');
-- 期望：返回 64 位小写十六进制串。
