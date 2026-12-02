-- schema-v22：TCPay 第三版——每日签到（设计卡 §90）。
--
-- 只写文件、不跑库：跑库要站长亲口授权，主会话接手。
-- 必须在 schema-v19 之后跑（签到函数调 v19 的 tcpay_ensure_wallet；
-- 与 v20／v21 的先后无关）。v19／v20／v21 三文件一字不改。
--
-- 内容：
--   1) 新表 tcpay_checkins：一天一行，PK (user_id, checkin_date)
--      是防重复领的最后一道闸（函数内先查、唯一约束兜底并发）。
--   2) 新 RPC tcpay_checkin() / tcpay_checkin_status()：签到领币、
--      查今日状态。全部 security definer，revoke public/anon，
--      只授 authenticated；表对 authenticated 零直写（与 v19
--      五表同口径）。
--   3) admin_tcpay_overview() 在此 CREATE OR REPLACE 补一项
--      'total_checkin'（其余四项与 v19 逐字相同；revoke／grant
--      照 v19 原样重申）。CREATE OR REPLACE 不改函数的属主与
--      授权。
--
-- 币量口径（§90.0，写死在这里）：签到是新开的第三个产币口——
-- 设计稿 §1.5 原话，签到一旦开，全系统币量就不再是“只进两口”
-- 那么干净；本版经主会话派单开签到，即站长已拍板开这个口。
-- 守恒恒等式同步改成：全站余额 ＋ 托管中 ＝ 欢迎发放 ＋ 站长
-- 发放 ＋ 签到发放。v19 末尾的旧恒等式（只有欢迎＋站长发放
-- 两项）自此作废，验证以本文件末尾的新恒等式为准；v19 文件
-- 本身不动。
--
-- 暂定值（设计稿建议、站长未正式拍板；改只改这里）：
--   签到额 TCPAY_CHECKIN_AMOUNT = 10 金币／天（设计稿 §6 第 4 条
--   建议 5–10，取 10；客户端 TcpayLogic.CHECKIN_AMOUNT 同值）。
--   无连续奖励：每天固定 10，不搞连续天数。
--
-- 签到按服务器日期算一天：checkin_date 取数据库 CURRENT_DATE
-- （服务器时区），午夜前后可能与本地日期差一天——状态一律以
-- 服务器回读为准，客户端不自己算今天领没领。

-- ---------- 1. 签到表 ----------

create table if not exists public.tcpay_checkins (
  user_id      uuid not null references public.profiles (id) on delete cascade,
  checkin_date date not null,
  amount       bigint not null check (amount > 0),
  created_at   timestamptz not null default now(),
  primary key (user_id, checkin_date)
);

alter table public.tcpay_checkins enable row level security;

drop policy if exists "tcpay_checkins_own" on public.tcpay_checkins;
create policy "tcpay_checkins_own" on public.tcpay_checkins
  for select to authenticated
  using (user_id = auth.uid());

-- 读只给 authenticated；直写一律不给（本系统故意，见 v19 文件头）。
grant select on public.tcpay_checkins to authenticated;
revoke insert, update, delete on public.tcpay_checkins from authenticated;

-- ---------- 2. 签到 RPC ----------

-- 每日签到领币：一天一次，重装／换设备也不能重复领（服务端按
-- 日期守门）。返回 {already, amount, balance, checkin_date}：
-- already=true 表示今天已经领过，回的是今天已领的额与当前余额，
-- 不重复发币；already=false 表示本次刚领到。
create or replace function public.tcpay_checkin()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_today date := CURRENT_DATE;
  v_amount bigint := 10; -- 签到额：暂定值（见文件头），改只改这里。
  v_existing public.tcpay_checkins%rowtype;
  v_has boolean;
  v_bal bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  select * into v_existing from public.tcpay_checkins
   where user_id = v_uid and checkin_date = v_today;
  -- FOUND 只属于最近一条查询：先存下来，再查余额（否则余额
  -- 查询的 FOUND 会把“今天已领过”的判断顶掉，首签永远领不到）。
  v_has := found;
  select balance into v_bal from public.tcpay_wallets
   where user_id = v_uid;
  if v_has then
    return jsonb_build_object(
      'already', true, 'amount', v_existing.amount,
      'balance', v_bal, 'checkin_date', v_today
    );
  end if;
  update public.tcpay_wallets
     set balance = balance + v_amount, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, note)
  values
    (v_uid, v_amount, v_bal, 'checkin', '每日签到');
  begin
    insert into public.tcpay_checkins (user_id, checkin_date, amount)
    values (v_uid, v_today, v_amount);
  exception when unique_violation then
    -- 两人同时点、两路并发撞上唯一约束：币只发了一次，另一路
    -- 按“今天已领过”回，不重复发、不报错。
    select * into v_existing from public.tcpay_checkins
     where user_id = v_uid and checkin_date = v_today;
    return jsonb_build_object(
      'already', true, 'amount', v_existing.amount,
      'balance', v_bal, 'checkin_date', v_today
    );
  end;
  return jsonb_build_object(
    'already', false, 'amount', v_amount,
    'balance', v_bal, 'checkin_date', v_today
  );
end;
$$;
revoke all on function public.tcpay_checkin() from public, anon;
grant execute on function public.tcpay_checkin() to authenticated;

-- 今日签到状态：钱包没开过也回 checked_in=false，不报错（钱包页
-- NeedOpen 态本来就看不到签到卡）。返回 {checked_in, amount,
-- checkin_date}；amount 只在已领时有值。
create or replace function public.tcpay_checkin_status()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_today date := CURRENT_DATE;
  v_existing public.tcpay_checkins%rowtype;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  select * into v_existing from public.tcpay_checkins
   where user_id = v_uid and checkin_date = v_today;
  if found then
    return jsonb_build_object(
      'checked_in', true, 'amount', v_existing.amount,
      'checkin_date', v_today
    );
  end if;
  return jsonb_build_object(
    'checked_in', false, 'amount', null,
    'checkin_date', v_today
  );
end;
$$;
revoke all on function public.tcpay_checkin_status() from public, anon;
grant execute on function public.tcpay_checkin_status() to authenticated;

-- ---------- 3. 对账函数补一项（v19 定义的 supersede） ----------

-- 站长对账：全站总余额、欢迎发放总额、站长发放总额、签到发放
-- 总额、托管中金额。函数内 is_app_admin 判定（与 v19 同口径）。
-- 除 total_checkin 一项外，函数体与 v19 逐字相同。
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
    'total_checkin', (
      select coalesce(sum(delta), 0) from public.tcpay_ledger
       where kind = 'checkin'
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

-- ---------- 4. 跑后验证（应回的结果写在每条后面） ----------
--
-- 表在、RLS 开、SELECT 通、直写全拒（本系统故意，见 v19 文件头）：
-- select has_table_privilege('authenticated', 'public.tcpay_checkins', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_checkins', 'insert');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_checkins', 'update');
--   → false（故意）
--
-- 函数在、definer 是、authenticated 能调、anon 不能调：
-- select proname, prosecdef from pg_proc
--  where proname in ('tcpay_checkin', 'tcpay_checkin_status', 'admin_tcpay_overview')
--  order by proname;
--   → 3 行，全部 prosecdef = true
-- select has_function_privilege('authenticated',
--          'public.tcpay_checkin()', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_checkin_status()', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.admin_tcpay_overview()', 'execute');
--   → true
-- select has_function_privilege('anon',
--          'public.tcpay_checkin()', 'execute');
--   → false
-- select has_function_privilege('anon',
--          'public.tcpay_checkin_status()', 'execute');
--   → false
--
-- 对账恒等式（新版，§90.0：v19 的旧恒等式自此作废）——
-- 全站余额 ＋ 托管中 ＝ 欢迎发放 ＋ 站长发放 ＋ 签到发放：
-- select
--   (select coalesce(sum(balance), 0) from public.tcpay_wallets)
--   + (select coalesce(sum(amount), 0) from public.tcpay_transfers where status = 'pending')
--   + (select coalesce(sum(total_amount - claimed_amount), 0)
--        from public.tcpay_packets where status = 'active')
--   =
--   (select coalesce(sum(delta), 0) from public.tcpay_ledger
--     where kind in ('welcome', 'admin_grant', 'checkin'))
--   as conserved;
