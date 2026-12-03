-- schema-v28：TCPay 钱包大版其二——群收款＋口令红包＋红包统计
-- （设计卡 §121.10／121.11／121.6）
--
-- 只写文件、不跑库：跑库要站长亲口授权，主会话接手。
-- 顺序：v27 之后跑（口令发包包 v27 的 tcpay_send_packet_pin；
-- 群收款付款调 v27 的 tcpay_check_pin）。v19–v27 一字不改。
--
-- 内容：
--   1) 群收款：新表 tcpay_collections（一单一行：群、发起人、
--      标题、每人金额、状态、7 天过期）＋ tcpay_collection_pays
--      （一单一人的付款行，PK 防重复付）。RLS：群成员可见；
--      authenticated 零直写。RPC：tcpay_create_collection /
--      tcpay_pay_collection / tcpay_collection_detail。钱是直接
--      到发起人账上的（不是托管）：过期后不再收款，已付的不退。
--   2) 口令红包：新表 tcpay_packet_passwords（packet_id →
--      salted-sha256 哈希）。RPC：tcpay_send_packet_pw（先调
--      v27 的 PIN 发送、再插密码行，同一事务）／
--      tcpay_claim_packet_pw（验口令再调 v19 的 claim）。
--   3) 红包统计：RPC tcpay_packet_stats(p_year)——我领到的
--      总金额、包数、手气最佳次数、按人列表（发我红包的人）。
--
-- 暂定值（设计卡 §121，改只改这里）：
--   群收款每人金额 1–1000（沿用单笔上限）；过期 7 天；标题
--   ≤40 字。口令 1–20 字。口令是朋友间共享的暗号（salted-
--   sha256 存哈希），防不知道口令的群友，不防截屏。
--
-- 币量口径：群收款与口令红包都是搬币（付款人出、发起人／领
-- 包人进），不新开产币口、不花币——恒等式不变
-- （余额 ＋ 托管 ＝ 欢迎 ＋ 站长 ＋ 签到）。
-- 新流水 kind：collect_out／collect_in（群收款）。口令红包
-- 沿用 packet_out／packet_in（口令只是领包的门，不另立账）。

create extension if not exists pgcrypto;

-- ---------- 1. 群收款表 ----------

create table if not exists public.tcpay_collections (
  id            uuid primary key default gen_random_uuid(),
  group_id      uuid not null,
  creator_id    uuid not null references public.profiles (id) on delete cascade,
  title         text not null,
  amount_each   bigint not null check (amount_each > 0),
  status        text not null default 'active', -- active / closed
  client_token  uuid not null,
  created_at    timestamptz not null default now(),
  expires_at    timestamptz not null,
  unique (creator_id, client_token)
);

alter table public.tcpay_collections enable row level security;

drop policy if exists "tcpay_collections_visible" on public.tcpay_collections;
create policy "tcpay_collections_visible" on public.tcpay_collections
  for select to authenticated
  using (public.is_group_member(group_id));

create table if not exists public.tcpay_collection_pays (
  collection_id uuid not null references public.tcpay_collections (id) on delete cascade,
  payer_id      uuid not null references public.profiles (id) on delete cascade,
  amount        bigint not null check (amount > 0),
  paid_at       timestamptz not null default now(),
  primary key (collection_id, payer_id)
);

alter table public.tcpay_collection_pays enable row level security;

drop policy if exists "tcpay_collection_pays_visible" on public.tcpay_collection_pays;
create policy "tcpay_collection_pays_visible" on public.tcpay_collection_pays
  for select to authenticated
  using (exists (
    select 1 from public.tcpay_collections c
     where c.id = collection_id and public.is_group_member(c.group_id)
  ));

-- 读只给群成员；直写一律不给（本系统故意，见 v19 文件头）。
grant select on public.tcpay_collections to authenticated;
grant select on public.tcpay_collection_pays to authenticated;
revoke insert, update, delete on public.tcpay_collections from authenticated;
revoke insert, update, delete on public.tcpay_collection_pays from authenticated;

-- ---------- 2. 群收款 RPC ----------

-- 发起群收款：我是群成员；标题 1–40 字；每人金额 1–1000；
-- 过期 7 天后不再收款。同一 client_token 重放回已建的那单。
create or replace function public.tcpay_create_collection(
  p_group_id uuid,
  p_title text,
  p_amount_each bigint,
  p_client_token uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_dup public.tcpay_collections%rowtype;
  v_id uuid;
  v_expires timestamptz;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_group_id is null or not public.is_group_member(p_group_id) then
    raise exception 'tcpay: not a group member';
  end if;
  if p_title is null or length(btrim(p_title)) < 1
     or length(btrim(p_title)) > 40 then
    raise exception 'tcpay: bad collection title';
  end if;
  if p_amount_each is null or p_amount_each < 1 or p_amount_each > 1000 then
    raise exception 'tcpay: amount out of range';
  end if;
  if p_client_token is null then
    raise exception 'tcpay: missing client token';
  end if;
  select * into v_dup from public.tcpay_collections
   where creator_id = v_uid and client_token = p_client_token;
  if found then
    return jsonb_build_object(
      'collection_id', v_dup.id, 'expires_at', v_dup.expires_at
    );
  end if;
  v_expires := now() + interval '7 days';
  insert into public.tcpay_collections
    (group_id, creator_id, title, amount_each, status,
     client_token, expires_at)
  values
    (p_group_id, v_uid, btrim(p_title), p_amount_each, 'active',
     p_client_token, v_expires)
  returning id into v_id;
  return jsonb_build_object(
    'collection_id', v_id, 'expires_at', v_expires
  );
end;
$$;
revoke all on function public.tcpay_create_collection(uuid, text, bigint, uuid) from public, anon;
grant execute on function public.tcpay_create_collection(uuid, text, bigint, uuid) to authenticated;

-- 付一份群收款：先验支付密码（v27 helper），再扣我、记账、
-- 插付款行。重复付靠 PK 拦、重放回已付；过期先关单再拒；
-- 每人每天对外发出超 5000 拒（转账＋红包＋礼物＋打赏＋群收款
-- 合计——v19 的原口径只算前两项，新 RPC 在此算全）。
create or replace function public.tcpay_pay_collection(
  p_collection_id uuid,
  p_client_token uuid,
  p_pay_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_collections%rowtype;
  v_existing public.tcpay_collection_pays%rowtype;
  v_bal bigint;
  v_sent_today bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_client_token is null then
    raise exception 'tcpay: missing client token';
  end if;
  perform public.tcpay_check_pin(v_uid, p_pay_password);
  select * into v_row from public.tcpay_collections
   where id = p_collection_id for update;
  if not found then
    raise exception 'tcpay: not found';
  end if;
  if not public.is_group_member(v_row.group_id) then
    raise exception 'tcpay: not a group member';
  end if;
  if v_row.status <> 'active' then
    raise exception 'tcpay: collection closed';
  end if;
  if now() > v_row.expires_at then
    update public.tcpay_collections set status = 'closed'
     where id = p_collection_id;
    raise exception 'tcpay: collection closed';
  end if;
  select * into v_existing from public.tcpay_collection_pays
   where collection_id = p_collection_id and payer_id = v_uid;
  if found then
    return jsonb_build_object(
      'status', 'already', 'amount', v_existing.amount
    );
  end if;
  select coalesce(sum(-delta), 0) into v_sent_today
    from public.tcpay_ledger
   where user_id = v_uid
     and kind in ('transfer_out', 'packet_out', 'gift_out',
                  'appreciation_out', 'collect_out')
     and created_at >= date_trunc('day', now());
  if v_sent_today + v_row.amount_each > 5000 then
    raise exception 'tcpay: daily limit exceeded';
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  perform public.tcpay_ensure_wallet(v_row.creator_id);
  select balance into v_bal from public.tcpay_wallets
   where user_id = v_uid for update;
  if v_bal is null or v_bal < v_row.amount_each then
    raise exception 'tcpay: insufficient balance';
  end if;
  update public.tcpay_wallets
     set balance = balance - v_row.amount_each, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note)
  values
    (v_uid, -v_row.amount_each, v_bal, 'collect_out',
     v_row.id, v_row.creator_id, v_row.title);
  update public.tcpay_wallets
     set balance = balance + v_row.amount_each, updated_at = now()
   where user_id = v_row.creator_id
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, counterparty, note)
  values
    (v_row.creator_id, v_row.amount_each, v_bal, 'collect_in',
     v_row.id, v_uid, v_row.title);
  begin
    insert into public.tcpay_collection_pays
      (collection_id, payer_id, amount)
    values
      (p_collection_id, v_uid, v_row.amount_each);
  exception when unique_violation then
    -- 并发双付撞上 PK：钱只扣了一次，另一路按已付回。
    return jsonb_build_object(
      'status', 'already', 'amount', v_row.amount_each
    );
  end;
  return jsonb_build_object(
    'status', 'paid', 'amount', v_row.amount_each
  );
end;
$$;
revoke all on function public.tcpay_pay_collection(uuid, uuid, text) from public, anon;
grant execute on function public.tcpay_pay_collection(uuid, uuid, text) to authenticated;

-- 群收款详情：单子＋已付名单（群成员可见）。过期未结的单
-- 在此顺手关掉再回（lazy-close，与红包同口径）。
create or replace function public.tcpay_collection_detail(
  p_collection_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_collections%rowtype;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  select * into v_row from public.tcpay_collections
   where id = p_collection_id;
  if not found then
    raise exception 'tcpay: not found';
  end if;
  if not public.is_group_member(v_row.group_id) then
    raise exception 'tcpay: not a group member';
  end if;
  if v_row.status = 'active' and now() > v_row.expires_at then
    update public.tcpay_collections set status = 'closed'
     where id = p_collection_id;
    v_row.status := 'closed';
  end if;
  return jsonb_build_object(
    'id', v_row.id,
    'group_id', v_row.group_id,
    'creator_id', v_row.creator_id,
    'title', v_row.title,
    'amount_each', v_row.amount_each,
    'status', v_row.status,
    'created_at', v_row.created_at,
    'expires_at', v_row.expires_at,
    'member_count', (
      select count(*) from public.group_members
       where group_id = v_row.group_id
    ),
    'paid_count', (
      select count(*) from public.tcpay_collection_pays
       where collection_id = p_collection_id
    ),
    'payers', coalesce((
      select jsonb_agg(
        jsonb_build_object(
          'payer_id', payer_id, 'amount', amount, 'paid_at', paid_at
        ) order by paid_at asc
      ) from public.tcpay_collection_pays
       where collection_id = p_collection_id
    ), '[]'::jsonb)
  );
end;
$$;
revoke all on function public.tcpay_collection_detail(uuid) from public, anon;
grant execute on function public.tcpay_collection_detail(uuid) to authenticated;

-- ---------- 3. 口令红包 ----------

create table if not exists public.tcpay_packet_passwords (
  packet_id     uuid primary key references public.tcpay_packets (id) on delete cascade,
  password_hash text not null
);

alter table public.tcpay_packet_passwords enable row level security;

-- 密码哈希行不对任何人开放 SELECT（连包的发送方也不必读它）；
-- 校验只走下面的 definer 函数。RLS 开着、策略一条不给，等于
-- 全拒直读；authenticated 零直写。
grant select on public.tcpay_packet_passwords to authenticated;
revoke insert, update, delete on public.tcpay_packet_passwords from authenticated;

-- 发口令红包：先调 v27 的 PIN 发送（支付密码在内验），再把
-- 口令哈希插进密码行——同一事务，包没发成则密码行也不落。
create or replace function public.tcpay_send_packet_pw(
  p_scope text,
  p_peer_or_group uuid,
  p_kind text,
  p_total bigint,
  p_count int,
  p_blessing text,
  p_skin text,
  p_client_token uuid,
  p_pay_password text,
  p_packet_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_res jsonb;
  v_packet_id uuid;
begin
  if p_packet_password is null
     or length(btrim(p_packet_password)) < 1
     or length(btrim(p_packet_password)) > 20 then
    raise exception 'tcpay: bad packet password';
  end if;
  v_res := public.tcpay_send_packet_pin(
    p_scope, p_peer_or_group, p_kind, p_total, p_count,
    p_blessing, p_skin, p_client_token, p_pay_password
  );
  v_packet_id := (v_res ->> 'packet_id')::uuid;
  insert into public.tcpay_packet_passwords
    (packet_id, password_hash)
  values
    (v_packet_id,
     encode(digest(btrim(p_packet_password) || v_packet_id::text, 'sha256'), 'hex'));
  return v_res;
end;
$$;
revoke all on function public.tcpay_send_packet_pw(text, uuid, text, bigint, int, text, text, uuid, text, text) from public, anon;
grant execute on function public.tcpay_send_packet_pw(text, uuid, text, bigint, int, text, text, uuid, text, text) to authenticated;

-- 领口令红包：验口令（salted-sha256，比对包 id 加盐的哈希），
-- 对了调 v19 的 claim；错了留在原地。没有密码行的包（普通
-- 红包被错调到这里）直接走普通领取。
create or replace function public.tcpay_claim_packet_pw(
  p_packet_id uuid,
  p_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_hash text;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  select password_hash into v_hash from public.tcpay_packet_passwords
   where packet_id = p_packet_id;
  if found then
    if p_password is null or
       encode(digest(btrim(p_password) || p_packet_id::text, 'sha256'), 'hex')
         <> v_hash then
      raise exception 'tcpay: wrong packet password';
    end if;
  end if;
  return public.tcpay_claim_packet(p_packet_id);
end;
$$;
revoke all on function public.tcpay_claim_packet_pw(uuid, text) from public, anon;
grant execute on function public.tcpay_claim_packet_pw(uuid, text) to authenticated;

-- ---------- 4. 红包统计 ----------

-- 我领到的红包统计（按年）：总金额、包数、手气最佳次数
-- （我是某只已领完拼手气包最大份的次数，并列取最早）、
-- 按人列表（发我红包的人：包数＋总金额，倒序）。年份空着
-- 算今年；年份不合法也算今年。
create or replace function public.tcpay_packet_stats(
  p_year int
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_year int := coalesce(
    nullif(p_year, 0),
    extract(year from now())::int
  );
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if v_year < 2000 or v_year > 2100 then
    v_year := extract(year from now())::int;
  end if;
  return jsonb_build_object(
    'year', v_year,
    'total_received', coalesce((
      select sum(c.amount) from public.tcpay_claims c
       where c.claimer_id = v_uid
         and extract(year from c.created_at) = v_year
    ), 0),
    'received_count', (
      select count(*) from public.tcpay_claims c
       where c.claimer_id = v_uid
         and extract(year from c.created_at) = v_year
    ),
    'lucky_best_count', (
      select count(*) from public.tcpay_packets p
       where p.kind = 'lucky' and p.status = 'drained'
         and (
           select claimer_id from public.tcpay_claims c
            where c.packet_id = p.id
            order by c.amount desc, c.created_at asc limit 1
         ) = v_uid
         and (
           select extract(year from c.created_at)
             from public.tcpay_claims c
            where c.packet_id = p.id
            order by c.amount desc, c.created_at asc limit 1
         ) = v_year
    ),
    'by_person', coalesce((
      select jsonb_agg(x order by x.total desc) from (
        select p.sender_id as sender_id,
               count(*) as count,
               sum(c.amount) as total
          from public.tcpay_claims c
          join public.tcpay_packets p on p.id = c.packet_id
         where c.claimer_id = v_uid
           and extract(year from c.created_at) = v_year
         group by p.sender_id
      ) x
    ), '[]'::jsonb)
  );
end;
$$;
revoke all on function public.tcpay_packet_stats(int) from public, anon;
grant execute on function public.tcpay_packet_stats(int) to authenticated;

-- ---------- 5. 跑后验证（应回的结果写在每条后面） ----------
--
-- 表在、RLS 开、SELECT 通、直写全拒（本系统故意，见 v19 文件头）：
-- select has_table_privilege('authenticated', 'public.tcpay_collections', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_collections', 'insert');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_collection_pays', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_packet_passwords', 'select');
--   → true（表级授权在；行级策略一条不给，直读行数为 0）
-- select has_table_privilege('authenticated', 'public.tcpay_packet_passwords', 'insert');
--   → false（故意）
--
-- 函数在、definer 是、authenticated 能调、anon 不能调：
-- select proname, prosecdef from pg_proc
--  where proname in ('tcpay_create_collection', 'tcpay_pay_collection',
--    'tcpay_collection_detail', 'tcpay_send_packet_pw',
--    'tcpay_claim_packet_pw', 'tcpay_packet_stats')
--  order by proname;
--   → 6 行，全部 prosecdef = true
-- select has_function_privilege('authenticated',
--          'public.tcpay_create_collection(uuid, text, bigint, uuid)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_packet_stats(int)', 'execute');
--   → true
-- select has_function_privilege('anon',
--          'public.tcpay_packet_stats(int)', 'execute');
--   → false
--
-- 恒等式不变（本文件只搬币）——仍按 v22 的新版核：
-- select
--   (select coalesce(sum(balance), 0) from public.tcpay_wallets)
--   + (select coalesce(sum(amount), 0) from public.tcpay_transfers where status = 'pending')
--   + (select coalesce(sum(total_amount - claimed_amount), 0)
--        from public.tcpay_packets where status = 'active')
--   =
--   (select coalesce(sum(delta), 0) from public.tcpay_ledger
--     where kind in ('welcome', 'admin_grant', 'checkin'))
--   as conserved;
