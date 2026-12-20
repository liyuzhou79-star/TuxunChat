-- TuxunChat schema v30 —— 跨 App 订单码付款（设计卡 §167、TCPAY-DESIGN.md 附记二）
--
-- 定位（写死，不许在别处松口）：订单码付款是跨 App 的「支持」通道，
-- 不是防破解：商家 App（先接 TuxunDL）在服务器建单、金额建单时锁死；
-- 用户在 TuxunChat 里凭 32 位码查单、确认、付款；商家解锁只认服务器
-- 的订单状态（tcpay_order_status），回跳链接本身什么都不证明。
-- 金额与商家名只认服务器返回的，码里、链接里、调用方传什么都不算数。
-- 码是一单一码、一次性、15 分钟过期；过期单不退钱（钱没出过付款人）。
-- 订单与流水是服务器明文元数据（站长可对账），与 TCPay §4.2 同口径；
-- 聊天内容仍端到端加密，与此无关。
--
-- 本文件一次到位（TuxunDL 1.7.5 直接用，不再跑 schema）：
--   1) 三张表：tcpay_merchants（商家注册表，种子只有 tuxundl 一行）/
--      tcpay_merchant_wallets（商家账本，付一单进一单的币）/
--      tcpay_merchant_products（商品注册表：固定价，建单只传
--      product_id，商品名/金额取表里）/ tcpay_orders（订单：商家
--      app、商品名、锁死金额、32 位码、
--      状态 pending/paid/expired、15 分钟过期、商家 client_token
--      幂等）。余额 check ≥0；流水只追加；建单 (merchant_app,
--      client_token) 唯一（商家重试不建第二单）；付款行锁＋状态
--      检查（防重扣的真闸）。
--   2) RLS：三表全开，authenticated／anon 对三表零直写（SELECT 也
--      全关——客户端读单只走 RPC，不直读表），和 v19 一个口径。
--   3) RPC：tcpay_create_order（商家建单，anon 也能调——商家 App
--      没有 TuxunChat 的登录态，只能拿 anon key；§169 组合拳：
--      商家密钥哈希校验（哈希未设一律拒建）＋商品注册表固定价＋
--      待付上限 100＋入口先扫过期＋1 分钟建单限流。老实话：密钥
--      嵌在商家 APK 里可被提取，挡脚本冒充、挡不住拆包，所以多
--      道门叠加）/
--      tcpay_order_detail（凭码查单，authenticated；返回商家名／
--      商品名／锁死金额／过期时间／回跳 scheme）/
--      tcpay_pay_order（原子执行：行锁＋仍 pending＋未过期＋PIN 对
--      ＋余额够 → 扣付款人＋商家钱包进账＋改 paid＋记 order_out
--      流水，一气呵成；payer_client_token 是付款重试的审计 trail）/
--      tcpay_order_status（商家验单用，anon＋authenticated；只返回
--      订单号／状态／金额／付款时间，不返回付款人）/
--      tcpay_sweep_expired_orders（定时任务专用，App 永不调）/
--      admin_tcpay_overview（v29 的 supersede：新增
--      total_merchant_balance）。另有一个内部 helper
--      tcpay_settle_order：不授任何人，只给上面的 definer 函数调。
--   4) 过期结算双保险：除 sweep 外的每个查单／付款函数入口先做
--      lazy-settle（碰到过期未结的行先改 expired 再继续），定时
--      结算只是第二道（v19 同款）。
--
-- 暂定值（设计稿建议、站长未正式拍板；改只改这里，不动调用方）：
--   订单过期 15 分钟；商品固定价在注册表（1–10000 金币）；
--   同商家待付单上限 100；同商家 1 分钟建单上限 60。
--
-- 币量口径（本文件改恒等式，v29 的旧恒等式自此作废）：
--   全站用户余额 ＋ 全站商家余额 ＋ 托管中 ＋ 装扮消费总额
--   ＝ 欢迎发放 ＋ 站长发放 ＋ 签到发放（含 checkin_bonus)。
--   付一单是搬币（用户钱包 → 商家钱包），不是烧币，所以恒等式
--   只加「全站商家余额」一项，不加消费项。
--
-- 授权照 v15 教训同批带齐：函数 execute 按下面第 5 节逐个授，
-- revoke public / anon；表对 authenticated／anon 的 SELECT／
-- INSERT／UPDATE／DELETE 全 false（故意——不给直写，验证项和别
-- 的表相反，文件里写明，免得日后有人当漏授「修」掉）。
-- tcpay_settle_order 与 tcpay_sweep_expired_orders 故意不授
-- authenticated（服务器专用），验证时不要把它们算进「应为 true」
-- 的清单。
--
-- 本文件只写不跑：跑后台是站长在 Supabase 后台粘贴执行的事。
-- 另：v30 跑完之前，客户端的订单付款页遇到 RPC_MISSING 会明说
-- 「服务器还差一步」，绝不假装能付。

-- ---------- 1. 商家注册表 ----------

create table if not exists public.tcpay_merchants (
  merchant_app text primary key,
  display_name text not null,
  return_scheme text not null,
  -- §169：商家密钥的 SHA-256 哈希（小写十六进制）。种子行故意
  -- 不预置：哈希为空时建单一律拒绝（fail-closed）。站长本地生成
  -- 随机密钥后只把哈希写进来，原值经站长之手进商家 App 构建，
  -- 绝不进仓库/聊天/日志。
  api_key_hash text,
  created_at timestamptz not null default now()
);

-- 种子：只有 TuxunDL 一个商家。显示名与回跳 scheme 只认这张表，
-- 调用方传什么都不算数。TuxunDown 以后要接就是站长往表里插一行，
-- 不用改 schema。
insert into public.tcpay_merchants (merchant_app, display_name, return_scheme)
values ('tuxundl', 'TuxunDL', 'tuxundl')
on conflict (merchant_app) do nothing;

-- ---------- 1b. 商品注册表（§169 固定价） ----------

create table if not exists public.tcpay_merchant_products (
  merchant_app text not null references public.tcpay_merchants (merchant_app),
  product_id text not null,
  item text not null,
  amount bigint not null check (amount between 1 and 10000),
  active boolean not null default true,
  primary key (merchant_app, product_id)
);

-- 种子：TuxunDL 买断 120 金币（站长 2026-12-04 定的价）。
insert into public.tcpay_merchant_products (merchant_app, product_id, item, amount)
values ('tuxundl', 'buyout', 'TuxunDL 买断', 120)
on conflict (merchant_app, product_id) do nothing;

-- ---------- 2. 商家账本 ----------

create table if not exists public.tcpay_merchant_wallets (
  merchant_app text primary key references public.tcpay_merchants (merchant_app),
  balance bigint not null default 0 check (balance >= 0),
  updated_at timestamptz not null default now()
);

-- ---------- 3. 订单表 ----------

create table if not exists public.tcpay_orders (
  id uuid primary key default gen_random_uuid(),
  merchant_app text not null references public.tcpay_merchants (merchant_app),
  item text not null,
  amount bigint not null check (amount between 1 and 10000),
  code text not null unique,
  status text not null default 'pending'
    check (status in ('pending', 'paid', 'expired')),
  client_token text not null,
  payer_id uuid references public.profiles (id) on delete set null,
  payer_client_token text,
  paid_at timestamptz,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  unique (merchant_app, client_token)
);

create index if not exists tcpay_orders_code
  on public.tcpay_orders (code);
create index if not exists tcpay_orders_merchant_pending
  on public.tcpay_orders (merchant_app, created_at desc)
  where status = 'pending';
create index if not exists tcpay_orders_payer
  on public.tcpay_orders (payer_id, created_at desc);

-- ---------- 4. RLS：三表全开，零直写 ----------

alter table public.tcpay_merchants enable row level security;
alter table public.tcpay_merchant_products enable row level security;
alter table public.tcpay_merchant_wallets enable row level security;
alter table public.tcpay_orders enable row level security;

-- 不建任何 policy：默认拒绝。客户端读单只走 RPC，不直读表。

-- ---------- 5. RPC ----------

-- 内部 helper：把一行过期未结的单改 expired。服务器专用，不授任何人。
create or replace function public.tcpay_settle_order(p_order_id uuid)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  update public.tcpay_orders
     set status = 'expired'
   where id = p_order_id
     and status = 'pending'
     and expires_at < now();
end;
$$;
revoke all on function public.tcpay_settle_order(uuid) from public, anon;

-- 商家建单。唯一一个 anon 也能调的写 RPC：商家 App 没有 TuxunChat
-- 的登录态，只能拿 anon key 调。§169 组合拳（密钥嵌 APK 可提取，
-- 不吹强鉴权）：商家密钥哈希校验（未设哈希一律拒）＋商品注册表
-- 固定价（调用方传不了金额/商品名）＋入口先扫本商家过期单＋
-- 待付上限 100＋1 分钟建单限流 60＋同 client_token 去重。
create or replace function public.tcpay_create_order(
  p_merchant_app text,
  p_merchant_key text,
  p_product_id text,
  p_client_token text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_key text := coalesce(p_merchant_key, '');
  v_token text := btrim(coalesce(p_client_token, ''));
  v_hash text;
  v_item text;
  v_amount bigint;
  v_code text;
  v_id uuid;
  v_status text;
  v_expires timestamptz;
  v_attempts int := 0;
begin
  select api_key_hash into v_hash
    from public.tcpay_merchants
   where merchant_app = p_merchant_app;
  if not found then
    raise exception 'tcpay: bad merchant';
  end if;
  if v_hash is null or v_hash = ''
     or encode(extensions.digest(v_key, 'sha256'), 'hex') <> v_hash then
    raise exception 'tcpay: bad merchant key';
  end if;
  select item, amount into v_item, v_amount
    from public.tcpay_merchant_products
   where merchant_app = p_merchant_app
     and product_id = p_product_id
     and active;
  if not found then
    raise exception 'tcpay: bad product';
  end if;
  if v_token = '' then
    raise exception 'tcpay: bad client token';
  end if;

  -- 幂等快路径：同商家同 token 重建，直接返回已有的那单。
  select id, code, status, expires_at into v_id, v_code, v_status, v_expires
    from public.tcpay_orders
   where merchant_app = p_merchant_app
     and client_token = v_token;
  if found then
    return jsonb_build_object(
      'order_id', v_id,
      'code', v_code,
      'status', v_status,
      'expires_at', v_expires
    );
  end if;

  -- 入口先扫本商家过期单，待付上限数的才是真待付。
  update public.tcpay_orders
     set status = 'expired'
   where merchant_app = p_merchant_app
     and status = 'pending'
     and expires_at < now();

  if (select count(*) from public.tcpay_orders
       where merchant_app = p_merchant_app and status = 'pending') >= 100 then
    raise exception 'tcpay: too many pending orders';
  end if;
  if (select count(*) from public.tcpay_orders
       where merchant_app = p_merchant_app
         and created_at > now() - interval '1 minute') >= 60 then
    raise exception 'tcpay: too many orders';
  end if;

  -- 码由服务器现生成（128 位随机，小写十六进制 32 位）。撞码概率
  -- 约等于零；unique_violation 一旦撞上就换码重试，最多 5 次。
  loop
    v_code := encode(extensions.gen_random_bytes(16), 'hex');
    begin
      insert into public.tcpay_orders
        (merchant_app, item, amount, code, client_token, expires_at)
      values
        (p_merchant_app, v_item, v_amount, v_code, v_token,
         now() + interval '15 minutes')
      on conflict (merchant_app, client_token) do nothing
      returning id, expires_at into v_id, v_expires;
    exception when unique_violation then
      v_attempts := v_attempts + 1;
      if v_attempts >= 5 then
        raise;
      end if;
      continue;
    end;
    if v_id is not null then
      exit;
    end if;
    select id, code, status, expires_at into v_id, v_code, v_status, v_expires
      from public.tcpay_orders
     where merchant_app = p_merchant_app
       and client_token = v_token;
    if found then
      return jsonb_build_object(
        'order_id', v_id,
        'code', v_code,
        'status', v_status,
        'expires_at', v_expires
      );
    end if;
    v_attempts := v_attempts + 1;
    if v_attempts >= 5 then
      raise exception 'tcpay: order create failed';
    end if;
  end loop;

  return jsonb_build_object(
    'order_id', v_id,
    'code', v_code,
    'status', 'pending',
    'expires_at', v_expires
  );
end;
$$;
revoke all on function public.tcpay_create_order(text, text, text, text) from public, anon;
grant execute on function public.tcpay_create_order(text, text, text, text) to anon, authenticated;

-- 凭码查单。页面显示的三样（商家名／商品名／锁死金额）全取这里，
-- 码里、链接里带什么都不信。
create or replace function public.tcpay_order_detail(
  p_code text
)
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
    raise exception 'tcpay: not logged in';
  end if;
  select o.id, o.merchant_app, m.display_name, o.item, o.amount,
         o.status, o.expires_at, m.return_scheme
    into v_row
    from public.tcpay_orders o
    join public.tcpay_merchants m on m.merchant_app = o.merchant_app
   where o.code = p_code;
  if not found then
    raise exception 'tcpay: order not found';
  end if;
  -- lazy-settle：这单过期了先改 expired 再回答。
  perform public.tcpay_settle_order(v_row.id);
  if v_row.expires_at < now() and v_row.status = 'pending' then
    v_row.status := 'expired';
  end if;
  return jsonb_build_object(
    'order_id', v_row.id,
    'merchant_app', v_row.merchant_app,
    'merchant_name', v_row.display_name,
    'item', v_row.item,
    'amount', v_row.amount,
    'status', v_row.status,
    'expires_at', v_row.expires_at,
    'return_scheme', v_row.return_scheme
  );
end;
$$;
revoke all on function public.tcpay_order_detail(text) from public, anon;
grant execute on function public.tcpay_order_detail(text) to authenticated;

-- 原子付款：行锁＋仍 pending＋未过期＋PIN 对＋余额够 → 扣付款人＋
-- 商家钱包进账＋改 paid＋记 order_out 流水，一气呵成。
-- 防重扣是两层：行锁＋状态检查是真闸（第二笔重试到行锁时已是 paid，
-- 直接返回已付结果，不再扣钱）；p_client_token 是客户端重试键＋
-- 审计 trail（写在订单行上，ledger 的 client_token 列是 uuid 型，
-- 付款人的 token 是文本，不往那列塞）。
create or replace function public.tcpay_pay_order(
  p_code text,
  p_client_token text,
  p_pay_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_order public.tcpay_orders%rowtype;
  v_balance bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not logged in';
  end if;
  select * into v_order
    from public.tcpay_orders
   where code = p_code
     for update;
  if not found then
    raise exception 'tcpay: order not found';
  end if;
  if v_order.status = 'paid' then
    -- 重试撞上的已付回包：直接返回已付结果，不再扣钱；不泄漏
    -- 是谁付的（余额取当前调用者的钱包，与付款人无关）。
    return jsonb_build_object(
      'ok', true,
      'order_id', v_order.id,
      'status', 'paid',
      'amount', v_order.amount,
      'balance', (
        select balance from public.tcpay_wallets where user_id = v_uid
      )
    );
  end if;
  if v_order.status = 'expired' or v_order.expires_at < now() then
    perform public.tcpay_settle_order(v_order.id);
    raise exception 'tcpay: order expired';
  end if;

  -- PIN：v27 的 helper。没设 PIN 的行不存在 → 通过；错 → 计数，
  -- 5 次锁 15 分钟。
  perform public.tcpay_check_pin(v_uid, p_pay_password);

  select balance into v_balance
    from public.tcpay_wallets
   where user_id = v_uid
     for update;
  if v_balance is null then
    raise exception 'tcpay: wallet not opened';
  end if;
  if v_balance < v_order.amount then
    raise exception 'tcpay: insufficient balance';
  end if;

  -- 扣付款人。
  update public.tcpay_wallets
     set balance = balance - v_order.amount,
         updated_at = now()
   where user_id = v_uid;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, ref_id, client_token)
  values
    (v_uid, -v_order.amount, v_balance - v_order.amount,
     'order_out', v_order.id, null);

  -- 商家钱包进账（无行则先插行）。
  insert into public.tcpay_merchant_wallets (merchant_app, balance)
  values (v_order.merchant_app, v_order.amount)
  on conflict (merchant_app) do update
    set balance = public.tcpay_merchant_wallets.balance + excluded.balance,
        updated_at = now();

  -- 改 paid（付款人／付款 token／付款时间一并写死，审计用）。
  update public.tcpay_orders
     set status = 'paid',
         payer_id = v_uid,
         payer_client_token = p_client_token,
         paid_at = now()
   where id = v_order.id;

  return jsonb_build_object(
    'ok', true,
    'order_id', v_order.id,
    'status', 'paid',
    'amount', v_order.amount,
    'balance', v_balance - v_order.amount
  );
end;
$$;
revoke all on function public.tcpay_pay_order(text, text, text) from public, anon;
grant execute on function public.tcpay_pay_order(text, text, text) to authenticated;

-- 商家验单用。只读：只返回订单号／状态／金额／付款时间，不返回
-- 付款人——商户验单不需要知道是谁付的。
create or replace function public.tcpay_order_status(
  p_order_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row record;
begin
  select id, status, amount, paid_at, expires_at
    into v_row
    from public.tcpay_orders
   where id = p_order_id;
  if not found then
    raise exception 'tcpay: order not found';
  end if;
  -- lazy-settle：这单过期了先改 expired 再回答。
  perform public.tcpay_settle_order(v_row.id);
  if v_row.expires_at < now() and v_row.status = 'pending' then
    v_row.status := 'expired';
  end if;
  return jsonb_build_object(
    'order_id', v_row.id,
    'status', v_row.status,
    'amount', v_row.amount,
    'paid_at', v_row.paid_at
  );
end;
$$;
revoke all on function public.tcpay_order_status(uuid) from public, anon;
grant execute on function public.tcpay_order_status(uuid) to anon, authenticated;

-- 定时扫过期单。服务器专用，App 永不调。
create or replace function public.tcpay_sweep_expired_orders()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_n int;
begin
  update public.tcpay_orders
     set status = 'expired'
   where status = 'pending'
     and expires_at < now();
  get diagnostics v_n = row_count;
  return v_n;
end;
$$;
revoke all on function public.tcpay_sweep_expired_orders() from public, anon;

-- ---------- 6. 对账函数补一项（v29 定义的 supersede） ----------

-- 站长对账：其余六项与 v29 逐字相同，新增 total_merchant_balance
-- （全站商家余额）。新恒等式：
--   全站用户余额 ＋ 全站商家余额 ＋ 托管中 ＋ 装扮消费总额
--   ＝ 欢迎发放 ＋ 站长发放 ＋ 签到发放（含 checkin_bonus)。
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
    'total_merchant_balance', (
      select coalesce(sum(balance), 0) from public.tcpay_merchant_wallets
    ),
    'total_welcome', (
      select coalesce(sum(delta), 0) from public.tcpay_ledger
       where kind = 'welcome'
    ),
    'total_admin_granted', (
      select coalesce(sum(delta), 0) from public.tcpay_ledger
       where kind = 'admin_grant'
    ),
    'total_checkin', (
      select coalesce(sum(delta), 0) from public.tcpay_ledger
       where kind in ('checkin', 'checkin_bonus')
    ),
    'total_cosmetic', (
      select coalesce(sum(-delta), 0) from public.tcpay_ledger
       where kind = 'cosmetic_out'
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

-- ---------- 7. 验证 SQL（跑完在 SQL 编辑器里逐条核对） ----------
--
-- 表存在＋RLS 开：
-- select tablename, rowsecurity from pg_tables
--  where schemaname = 'public'
--    and tablename in ('tcpay_merchants', 'tcpay_merchant_products', 'tcpay_merchant_wallets', 'tcpay_orders');
-- 期望：四行，rowsecurity 全 true。
--
-- 种子行：
-- select merchant_app, display_name, return_scheme, api_key_hash is not null as key_set
--   from public.tcpay_merchants;
-- 期望：一行（tuxundl / TuxunDL / tuxundl），key_set 在站长设哈希前为 false
-- （false 时建单一律拒，属预期）；设好后为 true。
-- select merchant_app, product_id, item, amount, active from public.tcpay_merchant_products;
-- 期望：一行（tuxundl / buyout / TuxunDL 买断 / 120 / true）。
--
-- 五个新函数全是 security definer：
-- select proname, prosecdef from pg_proc
--  where proname in ('tcpay_create_order', 'tcpay_order_detail',
--                    'tcpay_pay_order', 'tcpay_order_status',
--                    'tcpay_sweep_expired_orders', 'tcpay_settle_order')
--    and pronamespace = 'public'::regnamespace;
-- 期望：六行，prosecdef 全 true。
--
-- 函数授权（注意 create_order 与 order_status 的 anon 是 true，
-- 其余三者是 false；settle_order 与 sweep 两边都是 false）：
-- select has_function_privilege('anon', 'public.tcpay_create_order(text, text, text, text)', 'execute') as anon_create,
--        has_function_privilege('authenticated', 'public.tcpay_create_order(text, text, text, text)', 'execute') as auth_create,
--        has_function_privilege('anon', 'public.tcpay_order_detail(text)', 'execute') as anon_detail,
--        has_function_privilege('authenticated', 'public.tcpay_order_detail(text)', 'execute') as auth_detail,
--        has_function_privilege('anon', 'public.tcpay_pay_order(text, text, text)', 'execute') as anon_pay,
--        has_function_privilege('authenticated', 'public.tcpay_pay_order(text, text, text)', 'execute') as auth_pay,
--        has_function_privilege('anon', 'public.tcpay_order_status(uuid)', 'execute') as anon_status,
--        has_function_privilege('authenticated', 'public.tcpay_order_status(uuid)', 'execute') as auth_status,
--        has_function_privilege('anon', 'public.tcpay_sweep_expired_orders()', 'execute') as anon_sweep,
--        has_function_privilege('authenticated', 'public.tcpay_sweep_expired_orders()', 'execute') as auth_sweep,
--        has_function_privilege('anon', 'public.tcpay_settle_order(uuid)', 'execute') as anon_settle,
--        has_function_privilege('authenticated', 'public.tcpay_settle_order(uuid)', 'execute') as auth_settle;
-- 期望：anon_create true、auth_create true、anon_detail false、auth_detail true、
--        anon_pay false、auth_pay true、anon_status true、auth_status true、
--        anon_sweep false、auth_sweep false、anon_settle false、auth_settle false。
--
-- 四张表对 authenticated／anon 的直写权限（故意全 false）：
-- select has_table_privilege('authenticated', 'public.tcpay_orders', 'select') as auth_sel,
--        has_table_privilege('authenticated', 'public.tcpay_orders', 'insert') as auth_ins,
--        has_table_privilege('authenticated', 'public.tcpay_orders', 'update') as auth_upd,
--        has_table_privilege('authenticated', 'public.tcpay_orders', 'delete') as auth_del,
--        has_table_privilege('anon', 'public.tcpay_orders', 'select') as anon_sel,
--        has_table_privilege('authenticated', 'public.tcpay_merchants', 'select') as auth_m_sel,
--        has_table_privilege('authenticated', 'public.tcpay_merchant_wallets', 'select') as auth_w_sel;
-- 期望：全 false。
--
-- 新恒等式（v29 的旧恒等式自此作废，以本条为准）：
-- with sums as (
--   select
--     (select coalesce(sum(balance), 0) from public.tcpay_wallets) as user_bal,
--     (select coalesce(sum(balance), 0) from public.tcpay_merchant_wallets) as merchant_bal,
--     (select coalesce(sum(amount), 0) from public.tcpay_transfers where status = 'pending')
--       + (select coalesce(sum(total_amount - claimed_amount), 0)
--            from public.tcpay_packets where status = 'active') as escrow,
--     (select coalesce(sum(-delta), 0) from public.tcpay_ledger where kind = 'cosmetic_out') as cosmetic,
--     (select coalesce(sum(delta), 0) from public.tcpay_ledger where kind = 'welcome') as welcome,
--     (select coalesce(sum(delta), 0) from public.tcpay_ledger where kind = 'admin_grant') as granted,
--     (select coalesce(sum(delta), 0) from public.tcpay_ledger
--       where kind in ('checkin', 'checkin_bonus')) as checkin
-- )
-- select user_bal, merchant_bal, escrow, cosmetic, welcome, granted, checkin,
--        (user_bal + merchant_bal + escrow + cosmetic) = (welcome + granted + checkin) as conserved
--   from sums;
-- 期望：conserved = true。
--
-- 扩展函数调用在 pinned search_path 下可调（v27 的 42883 教训）：
-- select encode(extensions.gen_random_bytes(16), 'hex');
-- 期望：返回 32 位小写十六进制串。
-- select encode(extensions.digest('probe', 'sha256'), 'hex');
-- 期望：返回 64 位小写十六进制串（商家密钥校验同路，42883 即扩展没装对）。
