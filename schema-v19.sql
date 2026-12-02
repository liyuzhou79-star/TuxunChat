-- TuxunChat schema v19 —— TCPay 第一版（设计卡 §85、设计包 TCPAY-DESIGN.md）
--
-- 定位（写死，不许在别处松口）：TCPay 是纯虚拟金币，不能充值、
-- 不能提现、不能兑换现金。金币只从两个口子产生：新用户欢迎金
-- （每账号一次）与站长发放；转账与红包只是搬币，永不凭空多币。
--
-- 本文件一次到位（第二版红包直接用，不再跑 schema）：
--   1) 五张表：tcpay_wallets / tcpay_ledger / tcpay_transfers /
--      tcpay_packets / tcpay_claims。余额 check ≥0；流水只追加；
--      转账与红包 (sender_id, client_token) 唯一（幂等）；领取
--      记录 PK (packet_id, claimer_id)（防重复领的最后一道闸）。
--   2) RLS：五表全开，SELECT 只给与自己有关的；authenticated
--      对五表零 INSERT/UPDATE/DELETE 直写（和 invite_codes 一个
--      口径：无直接写权限，只走 RPC）。所有改账动作只能经下面
--      的 security definer 函数。
--   3) RPC：tcpay_open_wallet / tcpay_transfer /
--      tcpay_claim_transfer / tcpay_transfer_status /
--      tcpay_send_packet / tcpay_claim_packet / tcpay_packet_detail /
--      tcpay_settle_expired（定时任务专用，App 永不调）/
--      admin_tcpay_grant / admin_tcpay_overview /
--      admin_tcpay_ledger。另有三个内部 helper（tcpay_ensure_wallet /
--      tcpay_settle_transfer / tcpay_settle_packet）：不授任何
--      人，只给上面的 definer 函数在事务内调。
--   4) 过期退回双保险：除 settle 外的每个领取／详情函数入口先
--      做 lazy-settle（碰到过期未结的行先退回再继续），定时结算
--      只是第二道。
--
-- 暂定值（设计稿建议、站长未正式拍板；改只改这里，不动调用方）：
--   欢迎金币 TCPAY_WELCOME_AMOUNT = 200；单笔转账上限 1000；
--   单个红包总额上限 2000；每人每天发出上限 5000。
--
-- 授权照 v15 教训同批带齐：函数 execute 只给 authenticated，
-- revoke public / anon；表 SELECT 只给 authenticated；跑完用
-- 文件末尾的验证 SQL 自查——只验表在不在不算数，要验到权限。
-- 注意：本系统故意不给直写，验证项和别的表相反（INSERT /
-- UPDATE / DELETE 应为 false），文件里写明，免得日后有人当
-- 漏授「修」掉。tcpay_settle_expired 与三个 helper 故意不授
-- authenticated（服务器专用），验证时不要把它們算进「应为 true」
-- 的清单。

-- ---------- 0. 常量（暂定值，见文件头） ----------

-- 欢迎金币、单笔上限、日发出上限以函数内常量为准；这里只留
-- 一个地方给对账 SQL 用（欢迎发放总额 = 已开通数 × 200）。

-- ---------- 1. 五张表 ----------

create table if not exists public.tcpay_wallets (
  user_id    uuid primary key references public.profiles (id) on delete cascade,
  balance    bigint not null default 0 check (balance >= 0),
  welcomed   boolean not null default false,
  updated_at timestamptz not null default now()
);

create table if not exists public.tcpay_ledger (
  id            uuid primary key default gen_random_uuid(),
  user_id       uuid not null references public.profiles (id) on delete cascade,
  delta         bigint not null,
  balance_after bigint not null,
  kind          text not null,
  ref_id        uuid,
  counterparty  uuid,
  note          text,
  client_token  uuid,
  created_at    timestamptz not null default now()
);
create index if not exists tcpay_ledger_user_time
  on public.tcpay_ledger (user_id, created_at desc);

create table if not exists public.tcpay_transfers (
  id           uuid primary key default gen_random_uuid(),
  sender_id    uuid not null references public.profiles (id) on delete cascade,
  receiver_id  uuid not null references public.profiles (id) on delete cascade,
  amount       bigint not null check (amount > 0),
  note         text,
  status       text not null default 'pending'
               check (status in ('pending', 'claimed', 'refunded')),
  client_token uuid not null,
  created_at   timestamptz not null default now(),
  claimed_at   timestamptz,
  expires_at   timestamptz not null,
  unique (sender_id, client_token)
);
create index if not exists tcpay_transfers_receiver
  on public.tcpay_transfers (receiver_id, created_at desc);

create table if not exists public.tcpay_packets (
  id             uuid primary key default gen_random_uuid(),
  sender_id      uuid not null references public.profiles (id) on delete cascade,
  scope          text not null check (scope in ('dm', 'group')),
  peer_id        uuid references public.profiles (id) on delete cascade,
  group_id       uuid references public.groups (id) on delete cascade,
  kind           text not null check (kind in ('normal', 'lucky', 'gift')),
  skin           text,
  total_amount   bigint not null check (total_amount > 0),
  total_count    int not null check (total_count > 0),
  claimed_amount bigint not null default 0
                 check (claimed_amount >= 0 and claimed_amount <= total_amount),
  claimed_count  int not null default 0 check (claimed_count >= 0),
  blessing       text,
  status         text not null default 'active'
                 check (status in ('active', 'drained', 'closed')),
  client_token   uuid not null,
  created_at     timestamptz not null default now(),
  expires_at     timestamptz not null,
  unique (sender_id, client_token)
);
create index if not exists tcpay_packets_sender
  on public.tcpay_packets (sender_id, created_at desc);

create table if not exists public.tcpay_claims (
  packet_id  uuid not null references public.tcpay_packets (id) on delete cascade,
  claimer_id uuid not null references public.profiles (id) on delete cascade,
  amount     bigint not null check (amount > 0),
  created_at timestamptz not null default now(),
  primary key (packet_id, claimer_id)
);
create index if not exists tcpay_claims_packet
  on public.tcpay_claims (packet_id, created_at);

-- ---------- 2. RLS（只读自己有关的；改账只走 RPC） ----------

alter table public.tcpay_wallets enable row level security;
alter table public.tcpay_ledger enable row level security;
alter table public.tcpay_transfers enable row level security;
alter table public.tcpay_packets enable row level security;
alter table public.tcpay_claims enable row level security;

drop policy if exists "tcpay_wallets_own" on public.tcpay_wallets;
create policy "tcpay_wallets_own" on public.tcpay_wallets
  for select to authenticated
  using (user_id = auth.uid());

drop policy if exists "tcpay_ledger_own" on public.tcpay_ledger;
create policy "tcpay_ledger_own" on public.tcpay_ledger
  for select to authenticated
  using (user_id = auth.uid());

drop policy if exists "tcpay_transfers_party" on public.tcpay_transfers;
create policy "tcpay_transfers_party" on public.tcpay_transfers
  for select to authenticated
  using (sender_id = auth.uid() or receiver_id = auth.uid());

drop policy if exists "tcpay_packets_visible" on public.tcpay_packets;
create policy "tcpay_packets_visible" on public.tcpay_packets
  for select to authenticated
  using (
    sender_id = auth.uid()
    or peer_id = auth.uid()
    or (group_id is not null and public.is_group_member(group_id))
  );

drop policy if exists "tcpay_claims_visible" on public.tcpay_claims;
create policy "tcpay_claims_visible" on public.tcpay_claims
  for select to authenticated
  using (
    claimer_id = auth.uid()
    or exists (
      select 1 from public.tcpay_packets p
       where p.id = packet_id and p.sender_id = auth.uid()
    )
  );

-- 读权限只给 authenticated；直写一律不给（本系统故意，见文件头）。
grant select on public.tcpay_wallets to authenticated;
grant select on public.tcpay_ledger to authenticated;
grant select on public.tcpay_transfers to authenticated;
grant select on public.tcpay_packets to authenticated;
grant select on public.tcpay_claims to authenticated;
revoke insert, update, delete on public.tcpay_wallets from authenticated;
revoke insert, update, delete on public.tcpay_ledger from authenticated;
revoke insert, update, delete on public.tcpay_transfers from authenticated;
revoke insert, update, delete on public.tcpay_packets from authenticated;
revoke insert, update, delete on public.tcpay_claims from authenticated;

-- ---------- 3. 内部 helper（不授任何人，只给 definer 函数调） ----------

-- 钱包行不存在就建一行（余额 0、未领欢迎金），存在则不动。
-- 调用方随后自行 for update 加锁再读写余额。
create or replace function public.tcpay_ensure_wallet(p_uid uuid)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  insert into public.tcpay_wallets (user_id, balance, welcomed)
  values (p_uid, 0, false)
  on conflict (user_id) do nothing;
end;
$$;
revoke all on function public.tcpay_ensure_wallet(uuid) from public, anon;

-- 结算一笔过期的转账（pending 且已过 expires_at）：币退回发送方、
-- 记一笔 transfer_refund、状态改 refunded。未过期或已结清时原样
-- 返回当前状态，不动账。调用方须已在事务内（本函数不另开事务）。
create or replace function public.tcpay_settle_transfer(p_id uuid)
returns text
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.tcpay_transfers%rowtype;
  v_bal bigint;
begin
  select * into v_row from public.tcpay_transfers
   where id = p_id for update;
  if not found then
    return 'missing';
  end if;
  if v_row.status <> 'pending' then
    return v_row.status;
  end if;
  if now() <= v_row.expires_at then
    return 'pending';
  end if;
  perform public.tcpay_ensure_wallet(v_row.sender_id);
  update public.tcpay_wallets
     set balance = balance + v_row.amount, updated_at = now()
   where user_id = v_row.sender_id
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note)
  values
    (v_row.sender_id, v_row.amount, v_bal, 'transfer_refund',
     v_row.id, v_row.receiver_id, v_row.note);
  update public.tcpay_transfers set status = 'refunded' where id = p_id;
  return 'refunded';
end;
$$;
revoke all on function public.tcpay_settle_transfer(uuid) from public, anon;

-- 结算一个过期的红包（active 且已过 expires_at）：剩余未领部分
-- 退回发送方、记一笔 packet_refund、状态改 closed。已领完
-- （drained）或已结清时只改状态、不重复退。返回结清后状态。
create or replace function public.tcpay_settle_packet(p_id uuid)
returns text
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.tcpay_packets%rowtype;
  v_left bigint;
  v_bal bigint;
begin
  select * into v_row from public.tcpay_packets
   where id = p_id for update;
  if not found then
    return 'missing';
  end if;
  if v_row.status <> 'active' then
    return v_row.status;
  end if;
  if now() <= v_row.expires_at then
    return 'active';
  end if;
  v_left := v_row.total_amount - v_row.claimed_amount;
  if v_left > 0 then
    perform public.tcpay_ensure_wallet(v_row.sender_id);
    update public.tcpay_wallets
       set balance = balance + v_left, updated_at = now()
     where user_id = v_row.sender_id
     returning balance into v_bal;
    insert into public.tcpay_ledger
      (user_id, delta, balance_after, kind, ref_id, counterparty, note)
    values
      (v_row.sender_id, v_left, v_bal, 'packet_refund',
       v_row.id, v_row.peer_id, v_row.blessing);
  end if;
  update public.tcpay_packets set status = 'closed' where id = p_id;
  return 'closed';
end;
$$;
revoke all on function public.tcpay_settle_packet(uuid) from public, anon;

-- ---------- 4. 钱包 RPC ----------

-- 第一次打开钱包时建行；没领过欢迎金就发 200 并记流水。
-- 重复调用只回余额、不重发。返回 {balance, welcomed, granted}。
create or replace function public.tcpay_open_wallet()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bal bigint;
  v_welcomed boolean;
  v_granted bigint := 0;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  select balance, welcomed into v_bal, v_welcomed
    from public.tcpay_wallets where user_id = v_uid for update;
  if not v_welcomed then
    -- 欢迎金币 200：暂定值（设计稿建议、站长未正式拍板），改只改这里。
    v_granted := 200;
    update public.tcpay_wallets
       set balance = balance + v_granted, welcomed = true, updated_at = now()
     where user_id = v_uid
     returning balance into v_bal;
    insert into public.tcpay_ledger
      (user_id, delta, balance_after, kind, note)
    values
      (v_uid, v_granted, v_bal, 'welcome', '欢迎金币');
  end if;
  return jsonb_build_object(
    'balance', v_bal, 'welcomed', true, 'granted', v_granted
  );
end;
$$;
revoke all on function public.tcpay_open_wallet() from public, anon;
grant execute on function public.tcpay_open_wallet() to authenticated;

-- ---------- 5. 转账 RPC ----------

-- 发起转账：好友校验 → 上限 → 日发出上限 → 余额 → 扣我账、
-- 建 pending 转账行、记流水，一气呵成（同一事务）。
-- p_client_token 幂等：重放同一 token 直接回首次结果，不重复扣账。
-- 返回 {transfer_id, expires_at}。
create or replace function public.tcpay_transfer(
  p_to uuid,
  p_amount bigint,
  p_note text,
  p_client_token uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_dup public.tcpay_transfers%rowtype;
  v_bal bigint;
  v_sent_today bigint;
  v_id uuid;
  v_expires timestamptz;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_to is null or p_to = v_uid then
    raise exception 'tcpay: invalid receiver';
  end if;
  if p_amount is null or p_amount < 1 or p_amount > 1000 then
    raise exception 'tcpay: amount out of range';
  end if;
  if p_client_token is null then
    raise exception 'tcpay: missing client token';
  end if;
  -- 幂等重放：同一 (sender, token) 已有一笔，直接回它。
  select * into v_dup from public.tcpay_transfers
   where sender_id = v_uid and client_token = p_client_token;
  if found then
    return jsonb_build_object(
      'transfer_id', v_dup.id, 'expires_at', v_dup.expires_at
    );
  end if;
  -- 只能转给好友（friendships accepted，双向任一）。
  if not exists (
    select 1 from public.friendships f
     where f.status = 'accepted'
       and ((f.requester_id = v_uid and f.addressee_id = p_to)
         or (f.requester_id = p_to and f.addressee_id = v_uid))
  ) then
    raise exception 'tcpay: not a friend';
  end if;
  -- 每人每天发出上限 5000（转账＋红包合计，暂定值）。
  select coalesce(sum(-delta), 0) into v_sent_today
    from public.tcpay_ledger
   where user_id = v_uid
     and kind in ('transfer_out', 'packet_out')
     and created_at >= date_trunc('day', now());
  if v_sent_today + p_amount > 5000 then
    raise exception 'tcpay: daily limit exceeded';
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  select balance into v_bal from public.tcpay_wallets
   where user_id = v_uid for update;
  if v_bal < p_amount then
    raise exception 'tcpay: insufficient balance';
  end if;
  update public.tcpay_wallets
     set balance = balance - p_amount, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  v_expires := now() + interval '24 hours';
  insert into public.tcpay_transfers
    (sender_id, receiver_id, amount, note, status, client_token, expires_at)
  values
    (v_uid, p_to, p_amount, nullif(btrim(coalesce(p_note, '')), ''),
     'pending', p_client_token, v_expires)
  returning id into v_id;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note, client_token)
  values
    (v_uid, -p_amount, v_bal, 'transfer_out', v_id, p_to, p_note, p_client_token);
  return jsonb_build_object('transfer_id', v_id, 'expires_at', v_expires);
end;
$$;
revoke all on function public.tcpay_transfer(uuid, bigint, text, uuid) from public, anon;
grant execute on function public.tcpay_transfer(uuid, bigint, text, uuid) to authenticated;

-- 领取转账：只能接收方领；入口先 lazy-settle（过期就先退回再回答）；
-- 已领过重放回 claimed。返回 {status, amount}，
-- status 为 claimed / expired（已退回）/ refunded。
create or replace function public.tcpay_claim_transfer(p_transfer_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_transfers%rowtype;
  v_settled text;
  v_bal bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  v_settled := public.tcpay_settle_transfer(p_transfer_id);
  if v_settled = 'missing' then
    raise exception 'tcpay: not found';
  end if;
  if v_settled = 'refunded' then
    select * into v_row from public.tcpay_transfers where id = p_transfer_id;
    return jsonb_build_object('status', 'expired', 'amount', v_row.amount);
  end if;
  select * into v_row from public.tcpay_transfers
   where id = p_transfer_id for update;
  if v_row.receiver_id <> v_uid then
    raise exception 'tcpay: not the receiver';
  end if;
  if v_row.status = 'claimed' then
    return jsonb_build_object('status', 'claimed', 'amount', v_row.amount);
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  update public.tcpay_wallets
     set balance = balance + v_row.amount, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note)
  values
    (v_uid, v_row.amount, v_bal, 'transfer_in',
     v_row.id, v_row.sender_id, v_row.note);
  update public.tcpay_transfers
     set status = 'claimed', claimed_at = now()
   where id = p_transfer_id;
  return jsonb_build_object('status', 'claimed', 'amount', v_row.amount);
end;
$$;
revoke all on function public.tcpay_claim_transfer(uuid) from public, anon;
grant execute on function public.tcpay_claim_transfer(uuid) to authenticated;

-- 转账状态回读（卡片用）：当事人可见；入口先 lazy-settle。
-- 返回 {status, amount, claimed_at, expires_at}。
create or replace function public.tcpay_transfer_status(p_transfer_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_transfers%rowtype;
  v_settled text;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  v_settled := public.tcpay_settle_transfer(p_transfer_id);
  if v_settled = 'missing' then
    raise exception 'tcpay: not found';
  end if;
  select * into v_row from public.tcpay_transfers where id = p_transfer_id;
  if v_row.sender_id <> v_uid and v_row.receiver_id <> v_uid then
    raise exception 'tcpay: not found';
  end if;
  return jsonb_build_object(
    'status', v_row.status,
    'amount', v_row.amount,
    'claimed_at', v_row.claimed_at,
    'expires_at', v_row.expires_at
  );
end;
$$;
revoke all on function public.tcpay_transfer_status(uuid) from public, anon;
grant execute on function public.tcpay_transfer_status(uuid) to authenticated;

-- ---------- 6. 红包 RPC（第二版用；表与函数本版一次到位） ----------

-- 发红包／礼物：扣账、建包、记流水。dm 包对方须是好友；群包须是
-- 群成员；拼手气要求总额 ≥ 份数（每份至少 1 币）；礼物固定 1 份。
-- 返回 {packet_id, expires_at}。
create or replace function public.tcpay_send_packet(
  p_scope text,
  p_peer_or_group uuid,
  p_kind text,
  p_total bigint,
  p_count int,
  p_blessing text,
  p_skin text,
  p_client_token uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_dup public.tcpay_packets%rowtype;
  v_bal bigint;
  v_sent_today bigint;
  v_id uuid;
  v_expires timestamptz;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_scope not in ('dm', 'group') then
    raise exception 'tcpay: invalid scope';
  end if;
  if p_kind not in ('normal', 'lucky', 'gift') then
    raise exception 'tcpay: invalid kind';
  end if;
  if p_total is null or p_total < 1 or p_total > 2000 then
    raise exception 'tcpay: amount out of range';
  end if;
  if p_count is null or p_count < 1 then
    raise exception 'tcpay: invalid count';
  end if;
  if p_kind = 'gift' and p_count <> 1 then
    raise exception 'tcpay: invalid count';
  end if;
  if p_kind = 'lucky' and p_total < p_count then
    raise exception 'tcpay: amount out of range';
  end if;
  if p_client_token is null then
    raise exception 'tcpay: missing client token';
  end if;
  select * into v_dup from public.tcpay_packets
   where sender_id = v_uid and client_token = p_client_token;
  if found then
    return jsonb_build_object(
      'packet_id', v_dup.id, 'expires_at', v_dup.expires_at
    );
  end if;
  if p_scope = 'dm' then
    if p_peer_or_group is null or p_peer_or_group = v_uid then
      raise exception 'tcpay: invalid peer';
    end if;
    if not exists (
      select 1 from public.friendships f
       where f.status = 'accepted'
         and ((f.requester_id = v_uid and f.addressee_id = p_peer_or_group)
           or (f.requester_id = p_peer_or_group and f.addressee_id = v_uid))
    ) then
      raise exception 'tcpay: not a friend';
    end if;
  else
    if p_peer_or_group is null
       or not public.is_group_member(p_peer_or_group) then
      raise exception 'tcpay: not a group member';
    end if;
  end if;
  select coalesce(sum(-delta), 0) into v_sent_today
    from public.tcpay_ledger
   where user_id = v_uid
     and kind in ('transfer_out', 'packet_out')
     and created_at >= date_trunc('day', now());
  if v_sent_today + p_total > 5000 then
    raise exception 'tcpay: daily limit exceeded';
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  select balance into v_bal from public.tcpay_wallets
   where user_id = v_uid for update;
  if v_bal < p_total then
    raise exception 'tcpay: insufficient balance';
  end if;
  update public.tcpay_wallets
     set balance = balance - p_total, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  v_expires := now() + interval '24 hours';
  insert into public.tcpay_packets
    (sender_id, scope, peer_id, group_id, kind, skin,
     total_amount, total_count, blessing, status, client_token, expires_at)
  values
    (v_uid, p_scope,
     case when p_scope = 'dm' then p_peer_or_group end,
     case when p_scope = 'group' then p_peer_or_group end,
     p_kind, nullif(btrim(coalesce(p_skin, '')), ''),
     p_total, p_count, nullif(btrim(coalesce(p_blessing, '')), ''),
     'active', p_client_token, v_expires)
  returning id into v_id;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note, client_token)
  values
    (v_uid, -p_total, v_bal, 'packet_out', v_id,
     case when p_scope = 'dm' then p_peer_or_group end,
     p_blessing, p_client_token);
  return jsonb_build_object('packet_id', v_id, 'expires_at', v_expires);
end;
$$;
revoke all on function public.tcpay_send_packet(text, uuid, text, bigint, int, text, text, uuid) from public, anon;
grant execute on function public.tcpay_send_packet(text, uuid, text, bigint, int, text, text, uuid) to authenticated;

-- 抢／领红包：行锁排队逐个算，天然不超发；拼手气二倍均值法，
-- 每份至少 1 币、最后一份拿走全部剩余。返回 {amount, status}，
-- status 为 claimed / already（已领过）/ drained（领完了）/
-- expired（已过期退回）。
create or replace function public.tcpay_claim_packet(p_packet_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_packets%rowtype;
  v_settled text;
  v_mine bigint;
  v_left_amount bigint;
  v_left_count int;
  v_max bigint;
  v_amount bigint;
  v_bal bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  v_settled := public.tcpay_settle_packet(p_packet_id);
  if v_settled = 'missing' then
    raise exception 'tcpay: not found';
  end if;
  if v_settled = 'closed' then
    return jsonb_build_object('status', 'expired', 'amount', 0);
  end if;
  select * into v_row from public.tcpay_packets
   where id = p_packet_id for update;
  -- 可见性：dm 包只给对方，群包只给群成员，发送方自己不领。
  if v_row.sender_id = v_uid then
    raise exception 'tcpay: sender cannot claim';
  end if;
  if v_row.scope = 'dm' and v_row.peer_id <> v_uid then
    raise exception 'tcpay: not found';
  end if;
  if v_row.scope = 'group' and not public.is_group_member(v_row.group_id) then
    raise exception 'tcpay: not a group member';
  end if;
  if v_row.status = 'drained' then
    return jsonb_build_object('status', 'drained', 'amount', 0);
  end if;
  select amount into v_mine from public.tcpay_claims
   where packet_id = p_packet_id and claimer_id = v_uid;
  if found then
    return jsonb_build_object('status', 'already', 'amount', v_mine);
  end if;
  v_left_amount := v_row.total_amount - v_row.claimed_amount;
  v_left_count := v_row.total_count - v_row.claimed_count;
  if v_left_count <= 0 or v_left_amount <= 0 then
    update public.tcpay_packets set status = 'drained' where id = p_packet_id;
    return jsonb_build_object('status', 'drained', 'amount', 0);
  end if;
  if v_row.kind = 'lucky' and v_left_count > 1 then
    -- 二倍均值法，上限再卡一道：至少给后人每人留 1 币。
    v_max := greatest(1, (2 * v_left_amount) / v_left_count);
    v_amount := 1 + floor(random() * v_max)::bigint;
    v_amount := least(v_amount, v_left_amount - (v_left_count - 1));
  else
    -- 普通红包每份均分（整除余数归最后一份）；礼物 1 份全拿。
    if v_left_count = 1 then
      v_amount := v_left_amount;
    else
      v_amount := v_row.total_amount / v_row.total_count;
    end if;
  end if;
  if v_amount < 1 then
    v_amount := 1;
  end if;
  insert into public.tcpay_claims (packet_id, claimer_id, amount)
  values (p_packet_id, v_uid, v_amount);
  update public.tcpay_packets
     set claimed_amount = claimed_amount + v_amount,
         claimed_count = claimed_count + 1,
         status = case
           when claimed_count + 1 >= total_count then 'drained'
           else 'active' end
   where id = p_packet_id;
  perform public.tcpay_ensure_wallet(v_uid);
  update public.tcpay_wallets
     set balance = balance + v_amount, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note)
  values
    (v_uid, v_amount, v_bal,
     case when v_row.kind = 'gift' then 'gift_in' else 'packet_in' end,
     p_packet_id, v_row.sender_id, v_row.blessing);
  return jsonb_build_object('status', 'claimed', 'amount', v_amount);
end;
$$;
revoke all on function public.tcpay_claim_packet(uuid) from public, anon;
grant execute on function public.tcpay_claim_packet(uuid) to authenticated;

-- 红包详情：包的状态＋领取名单。可见性同 RLS 口径；入口先 lazy-settle。
-- 返回 {packet: {...}, claims: [{claimer_id, amount, created_at}]}。
create or replace function public.tcpay_packet_detail(p_packet_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_packets%rowtype;
  v_settled text;
  v_claims jsonb;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  v_settled := public.tcpay_settle_packet(p_packet_id);
  if v_settled = 'missing' then
    raise exception 'tcpay: not found';
  end if;
  select * into v_row from public.tcpay_packets where id = p_packet_id;
  if v_row.sender_id <> v_uid
     and not (v_row.scope = 'dm' and v_row.peer_id = v_uid)
     and not (v_row.scope = 'group' and v_row.group_id is not null
              and public.is_group_member(v_row.group_id)) then
    raise exception 'tcpay: not found';
  end if;
  select coalesce(jsonb_agg(
    jsonb_build_object(
      'claimer_id', claimer_id, 'amount', amount, 'created_at', created_at
    ) order by created_at
  ), '[]'::jsonb) into v_claims
    from public.tcpay_claims where packet_id = p_packet_id;
  return jsonb_build_object(
    'packet', jsonb_build_object(
      'id', v_row.id, 'sender_id', v_row.sender_id,
      'scope', v_row.scope, 'peer_id', v_row.peer_id,
      'group_id', v_row.group_id, 'kind', v_row.kind, 'skin', v_row.skin,
      'total_amount', v_row.total_amount, 'total_count', v_row.total_count,
      'claimed_amount', v_row.claimed_amount,
      'claimed_count', v_row.claimed_count,
      'blessing', v_row.blessing, 'status', v_row.status,
      'created_at', v_row.created_at, 'expires_at', v_row.expires_at
    ),
    'claims', v_claims
  );
end;
$$;
revoke all on function public.tcpay_packet_detail(uuid) from public, anon;
grant execute on function public.tcpay_packet_detail(uuid) to authenticated;

-- ---------- 7. 过期结算（定时任务专用；App 永不调；不授 authenticated） ----------

create or replace function public.tcpay_settle_expired()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_t int := 0;
  v_p int := 0;
  r record;
begin
  for r in select id from public.tcpay_transfers
            where status = 'pending' and expires_at < now() loop
    perform public.tcpay_settle_transfer(r.id);
    v_t := v_t + 1;
  end loop;
  for r in select id from public.tcpay_packets
            where status = 'active' and expires_at < now() loop
    perform public.tcpay_settle_packet(r.id);
    v_p := v_p + 1;
  end loop;
  return jsonb_build_object('transfers', v_t, 'packets', v_p);
end;
$$;
revoke all on function public.tcpay_settle_expired() from public, anon;

-- ---------- 8. 站长管理口（函数内 is_app_admin 判定） ----------

-- 站长发币：记一笔 admin_grant。返回 {balance}。
create or replace function public.admin_tcpay_grant(
  p_user uuid,
  p_amount bigint,
  p_note text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_bal bigint;
begin
  if v_uid is null or not public.is_app_admin(v_uid) then
    raise exception 'tcpay: not admin';
  end if;
  if p_user is null or p_amount is null or p_amount < 1 then
    raise exception 'tcpay: amount out of range';
  end if;
  perform public.tcpay_ensure_wallet(p_user);
  update public.tcpay_wallets
     set balance = balance + p_amount, updated_at = now()
   where user_id = p_user
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, counterparty, note)
  values
    (p_user, p_amount, v_bal, 'admin_grant', v_uid,
     nullif(btrim(coalesce(p_note, '')), ''));
  return jsonb_build_object('balance', v_bal);
end;
$$;
revoke all on function public.admin_tcpay_grant(uuid, bigint, text) from public, anon;
grant execute on function public.admin_tcpay_grant(uuid, bigint, text) to authenticated;

-- 站长对账：全站总余额、欢迎发放总额、站长发放总额、托管中金额。
create or replace function public.admin_tcpay_overview()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null or not public.is_app_admin(v_uid) then
    raise exception 'tcpay: not admin';
  end if;
  return jsonb_build_object(
    'total_balance', (
      select coalesce(sum(balance), 0) from public.tcpay_wallets
    ),
    'total_welcome', (
      select coalesce(sum(delta), 0) from public.tcpay_ledger
       where kind = 'welcome'
    ),
    'total_admin_granted', (
      select coalesce(sum(delta), 0) from public.tcpay_ledger
       where kind = 'admin_grant'
    ),
    'escrow_pending', (
      (select coalesce(sum(amount), 0) from public.tcpay_transfers
        where status = 'pending')
      + (select coalesce(sum(total_amount - claimed_amount), 0)
           from public.tcpay_packets where status = 'active')
    )
  );
end;
$$;
revoke all on function public.admin_tcpay_overview() from public, anon;
grant execute on function public.admin_tcpay_overview() to authenticated;

-- 站长查某人流水（最新 N 笔，上限 200）。
create or replace function public.admin_tcpay_ledger(
  p_user uuid,
  p_limit int
)
returns setof public.tcpay_ledger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null or not public.is_app_admin(v_uid) then
    raise exception 'tcpay: not admin';
  end if;
  return query
    select * from public.tcpay_ledger
     where user_id = p_user
     order by created_at desc
     limit least(greatest(coalesce(p_limit, 50), 1), 200);
end;
$$;
revoke all on function public.admin_tcpay_ledger(uuid, int) from public, anon;
grant execute on function public.admin_tcpay_ledger(uuid, int) to authenticated;

-- ---------- 9. 跑后验证（应回的结果写在每条后面） ----------
--
-- 表在、RLS 开、SELECT 通、直写全拒（本系统故意，见文件头）：
-- select has_table_privilege('authenticated', 'public.tcpay_wallets', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_ledger', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_transfers', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_packets', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_claims', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_wallets', 'insert');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_ledger', 'update');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_transfers', 'delete');
--   → false（故意）
--
-- 函数在、definer 是、authenticated 能调、anon 不能调
-- （tcpay_settle_expired 与三个 helper 不授 authenticated，验证时跳过）：
-- select proname, prosecdef from pg_proc
--  where proname like 'tcpay_%' or proname like 'admin_tcpay_%'
--  order by proname;
--   → 14 行：tcpay_claim_packet / tcpay_claim_transfer /
--     tcpay_ensure_wallet / tcpay_open_wallet / tcpay_packet_detail /
--     tcpay_send_packet / tcpay_settle_expired / tcpay_settle_packet /
--     tcpay_settle_transfer / tcpay_transfer / tcpay_transfer_status /
--     admin_tcpay_grant / admin_tcpay_ledger / admin_tcpay_overview
--     （全部 prosecdef = true）
-- select has_function_privilege('authenticated',
--          'public.tcpay_open_wallet()', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_transfer(uuid, bigint, text, uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_claim_transfer(uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_transfer_status(uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_send_packet(text, uuid, text, bigint, int, text, text, uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_claim_packet(uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_packet_detail(uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.admin_tcpay_grant(uuid, bigint, text)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.admin_tcpay_overview()', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.admin_tcpay_ledger(uuid, int)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_settle_expired()', 'execute');
--   → false（故意：定时任务专用）
-- select has_function_privilege('anon',
--          'public.tcpay_open_wallet()', 'execute');
--   → false
--
-- 对账恒等式（全站余额 ＋ 托管中 ＝ 欢迎发放 ＋ 站长发放），
-- 跑完 schema 后与每次大版本前各验一次：
-- select
--   (select coalesce(sum(balance), 0) from public.tcpay_wallets)
--   + (select coalesce(sum(amount), 0) from public.tcpay_transfers where status = 'pending')
--   + (select coalesce(sum(total_amount - claimed_amount), 0)
--        from public.tcpay_packets where status = 'active')
--   =
--   (select coalesce(sum(delta), 0) from public.tcpay_ledger
--     where kind in ('welcome', 'admin_grant'))
--   as conserved;
--   → true
