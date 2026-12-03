-- schema-v29：TCPay 钱包大版其三——签到连签奖励＋金币换装扮＋赞赏
-- （设计卡 §121.14／121.17／121.18）
--
-- 只写文件、不跑库：跑库要站长亲口授权，主会话接手。
-- 顺序：v27、v28 之后跑（打赏调 v27 的 tcpay_check_pin）。
-- v19–v28 一字不改。
--
-- 内容：
--   1) 连签奖励：不新开表——streak 从 tcpay_checkins（v22）
--      按日历天连着数。tcpay_checkin()／tcpay_checkin_status()
--      用 CREATE OR REPLACE 补返回 streak_days 与 streak_bonus
--      （CREATE OR REPLACE 不改函数的属主与授权）。
--   2) 金币换装扮：新表 tcpay_cosmetics_owned（谁买了哪款框）
--      ＋ tcpay_cosmetics_active（正在用哪款框，全体可读——
--      装扮是公开装饰，像昵称一样可被看见）。RPC：
--      tcpay_buy_cosmetic / tcpay_set_cosmetic /
--      tcpay_my_cosmetics。价格只写在服务器常量里。
--   3) 赞赏：新表 tcpay_appreciation_settings（每人自己的文案
--      ＋六档金额）。RPC：tcpay_set_appreciation_settings /
--      tcpay_appreciate（先验 PIN，再扣我、记账；只许打赏好友）。
--
-- 暂定值（设计卡 §121，改只改这里）：
--   签到基础仍是 10；连签奖励：逢 7 的倍数天 ＋20，逢 30 的
--   倍数天 ＋100（30 天那天只给 ＋100，不叠加 ＋20）。
--   装扮四款：金圈 50、紫圈 100、彩虹圈 200、星光圈 500。
--   赞赏文案 ≤60 字、6 档、每档 1–10000；单笔上限 1000、
--   每人每天对外发出上限 5000（转账＋红包＋礼物＋打赏＋群收款
--   合计）。
--
-- 币量口径（本文件改恒等式，写死在这里）：
--   装扮是花掉的币（出账、无对手方），连签奖励是新开的产币口
--   （kind='checkin_bonus'，并进签到发放）。新恒等式：
--   全站余额 ＋ 托管中 ＋ 装扮消费总额 ＝ 欢迎发放 ＋ 站长发放
--   ＋ 签到发放（含 checkin_bonus）。v22 的旧恒等式（没有装扮
--   消费项）自此作废，验证以本文件末尾的新恒等式为准；
--   v22 文件本身不动。admin_tcpay_overview() 在此 CREATE OR
--   REPLACE：total_checkin 并进 checkin_bonus，新增
--   total_cosmetic 一项；其余四项与 v22 逐字相同。

-- ---------- 0. 连签天数 helper（内部用，不授任何人） ----------

-- 从 p_asof 往前连着数签到天数（p_asof 当天没签到则返回 0，
-- 调用方按需从昨天起数）。只给下面的 definer 函数调。
create or replace function public.tcpay_streak_days(
  p_uid uuid,
  p_asof date
)
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_streak int := 0;
  v_day date := p_asof;
begin
  loop
    if exists (
      select 1 from public.tcpay_checkins
       where user_id = p_uid and checkin_date = v_day
    ) then
      v_streak := v_streak + 1;
      v_day := v_day - 1;
    else
      return v_streak;
    end if;
  end loop;
end;
$$;
revoke all on function public.tcpay_streak_days(uuid, date) from public, anon;

-- 连签奖励额（纯规则）：逢 30 的倍数天 ＋100，逢 7 的倍数天
-- ＋20，其余 0。只给下面的 definer 函数调。
create or replace function public.tcpay_streak_bonus(
  p_streak int
)
returns bigint
language plpgsql
immutable
security definer
set search_path = public
as $$
begin
  if p_streak is null or p_streak < 1 then
    return 0;
  end if;
  if p_streak % 30 = 0 then
    return 100;
  end if;
  if p_streak % 7 = 0 then
    return 20;
  end if;
  return 0;
end;
$$;
revoke all on function public.tcpay_streak_bonus(int) from public, anon;

-- ---------- 1. 签到（v22 的两个函数，补连签） ----------

-- 每日签到领币（v22 原样＋连签）：一天一次；重放回已领的。
-- 返回补了 streak_days（本次领完后的连续天数）与 streak_bonus
-- （本日奖励额，0 表示今天没有里程碑）；奖励单独记一笔
-- checkin_bonus（与基础同一事务）。其余与 v22 逐字相同。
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
  v_streak int;
  v_bonus bigint;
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
    v_streak := public.tcpay_streak_days(v_uid, v_today);
    v_bonus := public.tcpay_streak_bonus(v_streak);
    return jsonb_build_object(
      'already', true, 'amount', v_existing.amount,
      'bonus', v_bonus, 'streak_days', v_streak,
      'balance', v_bal, 'checkin_date', v_today
    );
  end if;
  -- 今天还没领：连签是截至昨天的天数＋今天这一天。
  v_streak := public.tcpay_streak_days(v_uid, v_today - 1) + 1;
  v_bonus := public.tcpay_streak_bonus(v_streak);
  update public.tcpay_wallets
     set balance = balance + v_amount + v_bonus, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, note)
  values
    (v_uid, v_amount, v_bal - v_bonus, 'checkin', '每日签到');
  if v_bonus > 0 then
    insert into public.tcpay_ledger
      (user_id, delta, balance_after, kind, note)
    values
      (v_uid, v_bonus, v_bal, 'checkin_bonus',
       '连续签到' || v_streak || '天奖励');
  end if;
  begin
    insert into public.tcpay_checkins (user_id, checkin_date, amount)
    values (v_uid, v_today, v_amount);
  exception when unique_violation then
    -- 两人同时点、两路并发撞上唯一约束：币只发了一次，另一路
    -- 按“今天已领过”回，不重复发、不报错。
    select * into v_existing from public.tcpay_checkins
     where user_id = v_uid and checkin_date = v_today;
    v_streak := public.tcpay_streak_days(v_uid, v_today);
    v_bonus := public.tcpay_streak_bonus(v_streak);
    return jsonb_build_object(
      'already', true, 'amount', v_existing.amount,
      'bonus', v_bonus, 'streak_days', v_streak,
      'balance', v_bal, 'checkin_date', v_today
    );
  end;
  return jsonb_build_object(
    'already', false, 'amount', v_amount,
    'bonus', v_bonus, 'streak_days', v_streak,
    'balance', v_bal, 'checkin_date', v_today
  );
end;
$$;
revoke all on function public.tcpay_checkin() from public, anon;
grant execute on function public.tcpay_checkin() to authenticated;

-- 今日签到状态（v22 原样＋连签）：返回补 streak_days（已领则
-- 截至今天，未领则截至昨天）与 streak_bonus（已领是今天已拿
-- 的奖励，未领是今天领了能拿的奖励）。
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
  v_checked boolean;
  v_streak int;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  select * into v_existing from public.tcpay_checkins
   where user_id = v_uid and checkin_date = v_today;
  v_checked := found;
  if v_checked then
    v_streak := public.tcpay_streak_days(v_uid, v_today);
    return jsonb_build_object(
      'checked_in', true, 'amount', v_existing.amount,
      'bonus', public.tcpay_streak_bonus(v_streak),
      'streak_days', v_streak,
      'checkin_date', v_today
    );
  end if;
  v_streak := public.tcpay_streak_days(v_uid, v_today - 1);
  return jsonb_build_object(
    'checked_in', false, 'amount', null,
    'bonus', public.tcpay_streak_bonus(v_streak + 1),
    'streak_days', v_streak,
    'checkin_date', v_today
  );
end;
$$;
revoke all on function public.tcpay_checkin_status() from public, anon;
grant execute on function public.tcpay_checkin_status() to authenticated;

-- ---------- 2. 对账函数补两项（v22 定义的 supersede） ----------

-- 站长对账：total_checkin 并进 checkin_bonus；新增
-- total_cosmetic（装扮消费总额）。其余四项与 v22 逐字相同。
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

-- ---------- 3. 金币换装扮 ----------

create table if not exists public.tcpay_cosmetics_owned (
  user_id      uuid not null references public.profiles (id) on delete cascade,
  cosmetic_key text not null,
  purchased_at timestamptz not null default now(),
  primary key (user_id, cosmetic_key)
);

alter table public.tcpay_cosmetics_owned enable row level security;

drop policy if exists "tcpay_cosmetics_owned_own" on public.tcpay_cosmetics_owned;
create policy "tcpay_cosmetics_owned_own" on public.tcpay_cosmetics_owned
  for select to authenticated
  using (user_id = auth.uid());

create table if not exists public.tcpay_cosmetics_active (
  user_id      uuid primary key references public.profiles (id) on delete cascade,
  cosmetic_key text not null,
  updated_at   timestamptz not null default now()
);

alter table public.tcpay_cosmetics_active enable row level security;

-- 正在用的框是公开装饰（像昵称一样可被看见）：全体
-- authenticated 都能 SELECT；写只走下面的 RPC。
drop policy if exists "tcpay_cosmetics_active_all" on public.tcpay_cosmetics_active;
create policy "tcpay_cosmetics_active_all" on public.tcpay_cosmetics_active
  for select to authenticated
  using (true);

-- 读按上面两条策略；直写一律不给（本系统故意，见 v19 文件头）。
grant select on public.tcpay_cosmetics_owned to authenticated;
grant select on public.tcpay_cosmetics_active to authenticated;
revoke insert, update, delete on public.tcpay_cosmetics_owned from authenticated;
revoke insert, update, delete on public.tcpay_cosmetics_active from authenticated;

-- 买一款框：价格只写在服务器常量里（金圈 50、紫圈 100、
-- 彩虹圈 200、星光圈 500，暂定值）。扣账、记 cosmetic_out、
-- 已拥有报 'tcpay: already owned'（不重复扣）。
create or replace function public.tcpay_buy_cosmetic(
  p_key text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_price bigint;
  v_bal bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  v_price := case p_key
    when 'gold' then 50
    when 'purple' then 100
    when 'rainbow' then 200
    when 'star' then 500
    else null end;
  if v_price is null then
    raise exception 'tcpay: bad cosmetic';
  end if;
  if exists (
    select 1 from public.tcpay_cosmetics_owned
     where user_id = v_uid and cosmetic_key = p_key
  ) then
    raise exception 'tcpay: already owned';
  end if;
  perform public.tcpay_ensure_wallet(v_uid);
  select balance into v_bal from public.tcpay_wallets
   where user_id = v_uid for update;
  if v_bal is null or v_bal < v_price then
    raise exception 'tcpay: insufficient balance';
  end if;
  update public.tcpay_wallets
     set balance = balance - v_price, updated_at = now()
   where user_id = v_uid
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, note)
  values
    (v_uid, -v_price, v_bal, 'cosmetic_out', p_key);
  insert into public.tcpay_cosmetics_owned (user_id, cosmetic_key)
  values (v_uid, p_key);
  return jsonb_build_object(
    'ok', true, 'key', p_key, 'balance', v_bal
  );
end;
$$;
revoke all on function public.tcpay_buy_cosmetic(text) from public, anon;
grant execute on function public.tcpay_buy_cosmetic(text) to authenticated;

-- 用一款框（须已拥有；空串＝卸下）。只改 active 表，不动账。
create or replace function public.tcpay_set_cosmetic(
  p_key text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_key is null or p_key = '' then
    delete from public.tcpay_cosmetics_active where user_id = v_uid;
    return jsonb_build_object('ok', true, 'active', null);
  end if;
  if not exists (
    select 1 from public.tcpay_cosmetics_owned
     where user_id = v_uid and cosmetic_key = p_key
  ) then
    raise exception 'tcpay: not owned';
  end if;
  insert into public.tcpay_cosmetics_active (user_id, cosmetic_key)
  values (v_uid, p_key)
  on conflict (user_id) do update
    set cosmetic_key = excluded.cosmetic_key,
        updated_at = now();
  return jsonb_build_object('ok', true, 'active', p_key);
end;
$$;
revoke all on function public.tcpay_set_cosmetic(text) from public, anon;
grant execute on function public.tcpay_set_cosmetic(text) to authenticated;

-- 我的装扮：已拥有的款＋正在用的款。客户端商店页一次读齐。
create or replace function public.tcpay_my_cosmetics()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  return jsonb_build_object(
    'owned', coalesce((
      select jsonb_agg(cosmetic_key)
        from public.tcpay_cosmetics_owned where user_id = v_uid
    ), '[]'::jsonb),
    'active', (
      select cosmetic_key from public.tcpay_cosmetics_active
       where user_id = v_uid
    )
  );
end;
$$;
revoke all on function public.tcpay_my_cosmetics() from public, anon;
grant execute on function public.tcpay_my_cosmetics() to authenticated;

-- ---------- 4. 赞赏 ----------

create table if not exists public.tcpay_appreciation_settings (
  user_id    uuid primary key references public.profiles (id) on delete cascade,
  copy_text  text not null default '',
  amounts    int[] not null default '{}',
  updated_at timestamptz not null default now()
);

alter table public.tcpay_appreciation_settings enable row level security;

-- 档位与文案是公开的（扫码的人要读你的档位才打得赏）：
-- 全体 authenticated 都能 SELECT；写只走下面的 RPC。
drop policy if exists "tcpay_appreciation_settings_all" on public.tcpay_appreciation_settings;
create policy "tcpay_appreciation_settings_all" on public.tcpay_appreciation_settings
  for select to authenticated
  using (true);

-- 读给全体；直写一律不给（本系统故意，见 v19 文件头）。
grant select on public.tcpay_appreciation_settings to authenticated;
revoke insert, update, delete on public.tcpay_appreciation_settings from authenticated;

-- 设我的赞赏档位：文案 ≤60 字、6 档、每档 1–10000。
-- 空文案／空档位都许（没设好的人被扫码时对方只能自由金额）。
create or replace function public.tcpay_set_appreciation_settings(
  p_copy text,
  p_amounts int[]
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_copy text := coalesce(btrim(p_copy), '');
  v_amounts int[] := coalesce(p_amounts, '{}');
  v_a int;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if length(v_copy) > 60 then
    raise exception 'tcpay: copy too long';
  end if;
  if array_length(v_amounts, 1) is not null
     and array_length(v_amounts, 1) <> 6 then
    raise exception 'tcpay: bad amounts';
  end if;
  foreach v_a in array v_amounts loop
    if v_a is null or v_a < 1 or v_a > 10000 then
      raise exception 'tcpay: bad amounts';
    end if;
  end loop;
  insert into public.tcpay_appreciation_settings
    (user_id, copy_text, amounts)
  values
    (v_uid, v_copy, v_amounts)
  on conflict (user_id) do update
    set copy_text = excluded.copy_text,
        amounts = excluded.amounts,
        updated_at = now();
  return jsonb_build_object('ok', true);
end;
$$;
revoke all on function public.tcpay_set_appreciation_settings(text, int[]) from public, anon;
grant execute on function public.tcpay_set_appreciation_settings(text, int[]) to authenticated;

-- 打赏：先验支付密码（v27 helper），再扣我、记账。只许打赏
-- 好友；单笔 1–1000；每人每天对外发出超 5000 拒（转账＋红包
-- ＋礼物＋打赏＋群收款合计）。note 存文案快照前 40 字。
create or replace function public.tcpay_appreciate(
  p_to uuid,
  p_amount bigint,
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
  v_bal bigint;
  v_sender_bal bigint;
  v_sent_today bigint;
  v_copy text;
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
  perform public.tcpay_check_pin(v_uid, p_pay_password);
  if not exists (
    select 1 from public.friendships f
     where f.status = 'accepted'
       and ((f.requester_id = v_uid and f.addressee_id = p_to)
         or (f.requester_id = p_to and f.addressee_id = v_uid))
  ) then
    raise exception 'tcpay: not a friend';
  end if;
  select coalesce(sum(-delta), 0) into v_sent_today
    from public.tcpay_ledger
   where user_id = v_uid
     and kind in ('transfer_out', 'packet_out', 'gift_out',
                  'appreciation_out', 'collect_out')
     and created_at >= date_trunc('day', now());
  if v_sent_today + p_amount > 5000 then
    raise exception 'tcpay: daily limit exceeded';
  end if;
  -- 幂等重放：同一 (sender, token) 已有一笔，直接回它。
  if exists (
    select 1 from public.tcpay_ledger
     where user_id = v_uid and kind = 'appreciation_out'
       and client_token = p_client_token
  ) then
    select balance into v_bal from public.tcpay_wallets
     where user_id = v_uid;
    return jsonb_build_object('ok', true, 'balance', v_bal);
  end if;
  select copy_text into v_copy from public.tcpay_appreciation_settings
   where user_id = p_to;
  perform public.tcpay_ensure_wallet(v_uid);
  perform public.tcpay_ensure_wallet(p_to);
  select balance into v_bal from public.tcpay_wallets
   where user_id = v_uid for update;
  if v_bal is null or v_bal < p_amount then
    raise exception 'tcpay: insufficient balance';
  end if;
  update public.tcpay_wallets
     set balance = balance - p_amount, updated_at = now()
   where user_id = v_uid
   returning balance into v_sender_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, counterparty, note, client_token)
  values
    (v_uid, -p_amount, v_sender_bal, 'appreciation_out', p_to,
     left(coalesce(v_copy, ''), 40), p_client_token);
  update public.tcpay_wallets
     set balance = balance + p_amount, updated_at = now()
   where user_id = p_to
   returning balance into v_bal;
  insert into public.tcpay_ledger
    (user_id, delta, balance_after, kind, counterparty, note, client_token)
  values
    (p_to, p_amount, v_bal, 'appreciation_in', v_uid,
     left(coalesce(v_copy, ''), 40), p_client_token);
  return jsonb_build_object('ok', true, 'balance', v_sender_bal);
end;
$$;
revoke all on function public.tcpay_appreciate(uuid, bigint, uuid, text) from public, anon;
grant execute on function public.tcpay_appreciate(uuid, bigint, uuid, text) to authenticated;

-- ---------- 5. 跑后验证（应回的结果写在每条后面） ----------
--
-- 表在、RLS 开、SELECT 通、直写全拒（本系统故意，见 v19 文件头）：
-- select has_table_privilege('authenticated', 'public.tcpay_cosmetics_owned', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_cosmetics_owned', 'insert');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_cosmetics_active', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_appreciation_settings', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_appreciation_settings', 'update');
--   → false（故意，写只走 RPC）
--
-- 函数在、definer 是、authenticated 能调、anon 不能调：
-- select proname, prosecdef from pg_proc
--  where proname in ('tcpay_streak_days', 'tcpay_streak_bonus',
--    'tcpay_checkin', 'tcpay_checkin_status', 'admin_tcpay_overview',
--    'tcpay_buy_cosmetic', 'tcpay_set_cosmetic', 'tcpay_my_cosmetics',
--    'tcpay_set_appreciation_settings', 'tcpay_appreciate')
--  order by proname;
--   → 10 行，全部 prosecdef = true
-- select has_function_privilege('authenticated',
--          'public.tcpay_checkin()', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_buy_cosmetic(text)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_streak_days(uuid, date)', 'execute');
--   → false（内部 helper，故意不授）
-- select has_function_privilege('authenticated',
--          'public.tcpay_streak_bonus(int)', 'execute');
--   → false（内部 helper，故意不授）
-- select has_function_privilege('anon',
--          'public.tcpay_checkin()', 'execute');
--   → false
--
-- 对账恒等式（新版，§121.17：v22 的旧恒等式自此作废）——
-- 全站余额 ＋ 托管中 ＋ 装扮消费总额 ＝ 欢迎发放 ＋ 站长发放
-- ＋ 签到发放（含 checkin_bonus）：
-- select
--   (select coalesce(sum(balance), 0) from public.tcpay_wallets)
--   + (select coalesce(sum(amount), 0) from public.tcpay_transfers where status = 'pending')
--   + (select coalesce(sum(total_amount - claimed_amount), 0)
--        from public.tcpay_packets where status = 'active')
--   + (select coalesce(sum(-delta), 0) from public.tcpay_ledger
--        where kind = 'cosmetic_out')
--   =
--   (select coalesce(sum(delta), 0) from public.tcpay_ledger
--     where kind in ('welcome', 'admin_grant', 'checkin', 'checkin_bonus'))
--   as conserved;
