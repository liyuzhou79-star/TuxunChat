-- schema-v27：TCPay 钱包大版其一——支付密码＋转账撤回＋待处理提醒
-- （设计卡 §121.1／121.13／121.16）
--
-- 只写文件、不跑库：跑库要站长亲口授权，主会话接手。
-- 顺序：v27 第一份跑（v28 的口令发包包 v27 的 PIN 发送；
-- v29 的打赏调 v27 的 PIN 校验 helper）。v19–v26 一字不改。
--
-- 内容：
--   1) 新表 tcpay_pay_passwords：6 位数字支付密码的 bcrypt
--      哈希＋输错计数＋锁定时间。RLS 全开：SELECT 只给本人；
--      authenticated 零直写（与 v19 五表同口径）。
--   2) 内部 helper tcpay_check_pin：不授任何人，只给下面的
--      发送包装在事务内调。无 PIN 行 → 通过；锁定期内 →
--      'tcpay: pin locked'；错 5 次锁 15 分钟；对了清计数。
--   3) RPC tcpay_pay_password_status / tcpay_set_pay_password /
--      tcpay_reset_pay_password：查状态、设改密码、忘记密码
--      （重登 10 分钟内才能重置——App 里没有手机号，这是唯一
--      不靠短信的找回路）。
--   4) 发送包装 tcpay_transfer_pin / tcpay_send_packet_pin：
--      先验 PIN，再原样调 v19 的 tcpay_transfer /
--      tcpay_send_packet（返回值原样透传）。v19 原函数不动，
--      留给旧版本客户端。
--   5) RPC tcpay_recall_transfer：发送方撤回未领的转账（未过期
--      才行；已过期／已领／已撤回时直接回当前状态，不重复退）。
--   6) RPC tcpay_pending_incoming：钱包「待处理」卡一次读齐——
--      我未领的转账与红包＋我发出的、还在 pending 的转账与红包。
--
-- 暂定值（设计卡 §121，改只改这里）：
--   支付密码 6 位纯数字；输错 5 次锁 15 分钟；忘记密码重登
--   窗口 10 分钟。密码本身只以 bcrypt 哈希存，客户端只在内存
--   里拿一次明文发 RPC，绝不落盘、不记日志。
--
-- 币量口径：本文件不新开产币口、不花币——恒等式不变
-- （余额 ＋ 托管 ＝ 欢迎 ＋ 站长 ＋ 签到）。
--
-- v27.1（2026-12-04）：pgcrypto 在本项目装在 extensions schema，
-- 函数又写死 set search_path = public，裸调 crypt()/gen_salt()
-- 会报 42883，设密码／改密码／忘 PIN／验 PIN 全死（02:25 实报，
-- 64 客户端参数名已对仍出那张卡；Supabase 只读探针已证实）。
-- 修法：四处调用一律写 extensions.crypt / extensions.gen_salt。
-- 其余一字不改，重跑本文件即生效（create or replace，全幂等）。

create extension if not exists pgcrypto;

-- ---------- 1. 支付密码表 ----------

create table if not exists public.tcpay_pay_passwords (
  user_id        uuid primary key references public.profiles (id) on delete cascade,
  password_hash  text not null,
  failed_attempts int not null default 0 check (failed_attempts >= 0),
  locked_until   timestamptz,
  updated_at     timestamptz not null default now()
);

alter table public.tcpay_pay_passwords enable row level security;

drop policy if exists "tcpay_pay_passwords_own" on public.tcpay_pay_passwords;
create policy "tcpay_pay_passwords_own" on public.tcpay_pay_passwords
  for select to authenticated
  using (user_id = auth.uid());

-- 读只给本人；直写一律不给（本系统故意，见 v19 文件头）。
grant select on public.tcpay_pay_passwords to authenticated;
revoke insert, update, delete on public.tcpay_pay_passwords from authenticated;

-- ---------- 2. PIN 校验 helper（内部用，不授任何人） ----------

-- 验支付密码：无 PIN 行 → 通过（没设密码的用户照常发钱）；
-- 锁定期内 → 报错；错 → 计数＋1，满 5 次锁 15 分钟；对 → 清计数。
-- 只给下面的 security definer 函数在事务内调。
create or replace function public.tcpay_check_pin(
  p_uid uuid,
  p_password text
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_row public.tcpay_pay_passwords%rowtype;
  v_attempts int;
begin
  select * into v_row from public.tcpay_pay_passwords
   where user_id = p_uid for update;
  if not found then
    return;
  end if;
  if v_row.locked_until is not null and now() < v_row.locked_until then
    raise exception 'tcpay: pin locked';
  end if;
  if p_password is null or p_password = '' or
     v_row.password_hash <> extensions.crypt(p_password, v_row.password_hash) then
    v_attempts := v_row.failed_attempts + 1;
    update public.tcpay_pay_passwords
       set failed_attempts = v_attempts,
           locked_until = case when v_attempts >= 5
             then now() + interval '15 minutes' else null end,
           updated_at = now()
     where user_id = p_uid;
    raise exception 'tcpay: wrong pin';
  end if;
  update public.tcpay_pay_passwords
     set failed_attempts = 0, locked_until = null, updated_at = now()
   where user_id = p_uid;
end;
$$;
revoke all on function public.tcpay_check_pin(uuid, text) from public, anon;

-- ---------- 3. 密码状态／设置／重置 ----------

-- 密码状态：设了没有、锁到什么时候。客户端据此决定确认页
-- 是出密码盘、还是出「先设密码」、还是出锁定文案。
create or replace function public.tcpay_pay_password_status()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_pay_passwords%rowtype;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  select * into v_row from public.tcpay_pay_passwords
   where user_id = v_uid;
  if not found then
    return jsonb_build_object(
      'has_password', false, 'locked_until', null
    );
  end if;
  return jsonb_build_object(
    'has_password', true,
    'locked_until', v_row.locked_until
  );
end;
$$;
revoke all on function public.tcpay_pay_password_status() from public, anon;
grant execute on function public.tcpay_pay_password_status() to authenticated;

-- 设／改支付密码：无旧行时 old 可空、直接设；有旧行时 old
-- 必须验过（走同一个 check_pin，错了照样计数＋锁）。新密码
-- 必须是 6 位纯数字，服务器再验一次。
create or replace function public.tcpay_set_pay_password(
  p_old_password text,
  p_new_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_has boolean;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_new_password is null or p_new_password !~ '^[0-9]{6}$' then
    raise exception 'tcpay: bad pin format';
  end if;
  select exists (
    select 1 from public.tcpay_pay_passwords where user_id = v_uid
  ) into v_has;
  if v_has then
    perform public.tcpay_check_pin(v_uid, p_old_password);
    update public.tcpay_pay_passwords
       set password_hash = extensions.crypt(p_new_password, extensions.gen_salt('bf')),
           failed_attempts = 0, locked_until = null, updated_at = now()
     where user_id = v_uid;
  else
    insert into public.tcpay_pay_passwords
      (user_id, password_hash)
    values
      (v_uid, extensions.crypt(p_new_password, extensions.gen_salt('bf')));
  end if;
  return jsonb_build_object('ok', true, 'has_password', true);
end;
$$;
revoke all on function public.tcpay_set_pay_password(text, text) from public, anon;
grant execute on function public.tcpay_set_pay_password(text, text) to authenticated;

-- 忘记密码：只认 10 分钟内刚登过录（auth.users.last_sign_in_at
-- 是服务器时间，客户端改不了表也骗不过）。过了窗口先去重登一次。
create or replace function public.tcpay_reset_pay_password(
  p_new_password text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_last timestamptz;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  if p_new_password is null or p_new_password !~ '^[0-9]{6}$' then
    raise exception 'tcpay: bad pin format';
  end if;
  select last_sign_in_at into v_last from auth.users where id = v_uid;
  if v_last is null or v_last < now() - interval '10 minutes' then
    raise exception 'tcpay: fresh login required';
  end if;
  insert into public.tcpay_pay_passwords
    (user_id, password_hash)
  values
    (v_uid, extensions.crypt(p_new_password, extensions.gen_salt('bf')))
  on conflict (user_id) do update
    set password_hash = excluded.password_hash,
        failed_attempts = 0, locked_until = null, updated_at = now();
  return jsonb_build_object('ok', true, 'has_password', true);
end;
$$;
revoke all on function public.tcpay_reset_pay_password(text) from public, anon;
grant execute on function public.tcpay_reset_pay_password(text) to authenticated;

-- ---------- 4. 发送包装（先验 PIN，再调 v19 原函数） ----------

-- 转账（PIN 版）：返回值与 tcpay_transfer 一字相同
-- {transfer_id, expires_at}，客户端不用改解析。
create or replace function public.tcpay_transfer_pin(
  p_to uuid,
  p_amount bigint,
  p_note text,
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
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  perform public.tcpay_check_pin(v_uid, p_pay_password);
  return public.tcpay_transfer(p_to, p_amount, p_note, p_client_token);
end;
$$;
revoke all on function public.tcpay_transfer_pin(uuid, bigint, text, uuid, text) from public, anon;
grant execute on function public.tcpay_transfer_pin(uuid, bigint, text, uuid, text) to authenticated;

-- 发红包／礼物（PIN 版）：返回值与 tcpay_send_packet 一字相同
-- {packet_id, expires_at}，客户端不用改解析。
create or replace function public.tcpay_send_packet_pin(
  p_scope text,
  p_peer_or_group uuid,
  p_kind text,
  p_total bigint,
  p_count int,
  p_blessing text,
  p_skin text,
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
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  perform public.tcpay_check_pin(v_uid, p_pay_password);
  return public.tcpay_send_packet(
    p_scope, p_peer_or_group, p_kind, p_total, p_count,
    p_blessing, p_skin, p_client_token
  );
end;
$$;
revoke all on function public.tcpay_send_packet_pin(text, uuid, text, bigint, int, text, text, uuid, text) from public, anon;
grant execute on function public.tcpay_send_packet_pin(text, uuid, text, bigint, int, text, text, uuid, text) to authenticated;

-- ---------- 5. 转账撤回 ----------

-- 发送方撤回一笔还没被领的转账：状态改 refunded、币退回发送方、
-- 记一笔 transfer_refund（counterparty＝接收方、note 原样）。
-- 已过期 → 走 v19 的 settle（同样是退回）；已领／已撤回 →
-- 直接回当前状态，不重复退（幂等）；不是发送方 → 拒。
create or replace function public.tcpay_recall_transfer(
  p_transfer_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.tcpay_transfers%rowtype;
  v_bal bigint;
begin
  if v_uid is null then
    raise exception 'tcpay: not authenticated';
  end if;
  select * into v_row from public.tcpay_transfers
   where id = p_transfer_id for update;
  if not found then
    raise exception 'tcpay: not found';
  end if;
  if v_row.sender_id <> v_uid then
    raise exception 'tcpay: not sender';
  end if;
  if v_row.status <> 'pending' then
    return jsonb_build_object('status', v_row.status, 'amount', v_row.amount);
  end if;
  if now() > v_row.expires_at then
    perform public.tcpay_settle_transfer(p_transfer_id);
    return jsonb_build_object('status', 'refunded', 'amount', v_row.amount);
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
  update public.tcpay_transfers set status = 'refunded' where id = p_transfer_id;
  return jsonb_build_object('status', 'refunded', 'amount', v_row.amount);
end;
$$;
revoke all on function public.tcpay_recall_transfer(uuid) from public, anon;
grant execute on function public.tcpay_recall_transfer(uuid) to authenticated;

-- ---------- 6. 待处理提醒 ----------

-- 钱包「待处理」卡一次读齐：①我未领的转账（pending，receiver
-- 是我）与我能领的红包（1:1 对方是我、或我是群成员，且我没领过、
-- 包还在 active）；②我发出的、还在 pending 的转账与红包。
-- 过期的不列（下次碰到时 lazy-settle 会结掉）。每行带
-- expires_at，剩余时间由客户端算。
create or replace function public.tcpay_pending_incoming()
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
    'incoming', coalesce((
      select jsonb_agg(x) from (
        select 'transfer' as kind, t.id as id, t.sender_id as sender_id,
               t.amount as amount, t.expires_at as expires_at,
               null::uuid as group_id
          from public.tcpay_transfers t
         where t.receiver_id = v_uid and t.status = 'pending'
           and t.expires_at > now()
        union all
        select 'packet' as kind, p.id as id, p.sender_id as sender_id,
               p.total_amount as amount, p.expires_at as expires_at,
               p.group_id as group_id
          from public.tcpay_packets p
         where p.status = 'active' and p.expires_at > now()
           and p.sender_id <> v_uid
           and not exists (
             select 1 from public.tcpay_claims c
              where c.packet_id = p.id and c.claimer_id = v_uid
           )
           and (
             (p.scope = 'dm' and p.peer_id = v_uid)
             or (p.scope = 'group' and p.group_id is not null
                 and public.is_group_member(p.group_id))
           )
        order by expires_at asc
      ) x
    ), '[]'::jsonb),
    'outgoing', coalesce((
      select jsonb_agg(x) from (
        select 'transfer' as kind, t.id as id, t.receiver_id as other_id,
               t.amount as amount, t.expires_at as expires_at
          from public.tcpay_transfers t
         where t.sender_id = v_uid and t.status = 'pending'
           and t.expires_at > now()
        union all
        select 'packet' as kind, p.id as id,
               coalesce(p.peer_id, p.group_id) as other_id,
               p.total_amount as amount, p.expires_at as expires_at
          from public.tcpay_packets p
         where p.sender_id = v_uid and p.status = 'active'
           and p.expires_at > now()
        order by expires_at asc
      ) x
    ), '[]'::jsonb)
  );
end;
$$;
revoke all on function public.tcpay_pending_incoming() from public, anon;
grant execute on function public.tcpay_pending_incoming() to authenticated;

-- ---------- 7. 跑后验证（应回的结果写在每条后面） ----------
--
-- 表在、RLS 开、SELECT 通、直写全拒（本系统故意，见 v19 文件头）：
-- select has_table_privilege('authenticated', 'public.tcpay_pay_passwords', 'select');
--   → true
-- select has_table_privilege('authenticated', 'public.tcpay_pay_passwords', 'insert');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_pay_passwords', 'update');
--   → false（故意）
-- select has_table_privilege('authenticated', 'public.tcpay_pay_passwords', 'delete');
--   → false（故意）
--
-- 函数在、definer 是、authenticated 能调、anon 不能调：
-- select proname, prosecdef from pg_proc
--  where proname in ('tcpay_check_pin', 'tcpay_pay_password_status',
--    'tcpay_set_pay_password', 'tcpay_reset_pay_password',
--    'tcpay_transfer_pin', 'tcpay_send_packet_pin',
--    'tcpay_recall_transfer', 'tcpay_pending_incoming')
--  order by proname;
--   → 8 行，全部 prosecdef = true
-- select has_function_privilege('authenticated',
--          'public.tcpay_pay_password_status()', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_transfer_pin(uuid, bigint, text, uuid, text)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_send_packet_pin(text, uuid, text, bigint, int, text, text, uuid, text)', 'execute');
--   → true
-- select has_function_privilege('authenticated',
--          'public.tcpay_check_pin(uuid, text)', 'execute');
--   → false（内部 helper，故意不授）
-- select has_function_privilege('anon',
--          'public.tcpay_pay_password_status()', 'execute');
--   → false
--
-- 恒等式不变（本文件不新开产币口、不花币）——仍按 v22 的新版核：
-- select
--   (select coalesce(sum(balance), 0) from public.tcpay_wallets)
--   + (select coalesce(sum(amount), 0) from public.tcpay_transfers where status = 'pending')
--   + (select coalesce(sum(total_amount - claimed_amount), 0)
--        from public.tcpay_packets where status = 'active')
--   =
--   (select coalesce(sum(delta), 0) from public.tcpay_ledger
--     where kind in ('welcome', 'admin_grant', 'checkin'))
--   as conserved;
