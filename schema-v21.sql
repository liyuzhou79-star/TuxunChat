-- schema-v21：礼物流水标签修正（§88 F-T6）。
--
-- 只写文件、不跑库：跑库要站长亲口授权，主会话接手。
-- 必须在 schema-v19 之后跑：本文件只 CREATE OR REPLACE 两个
-- v19 已有的函数，不建表、不改 v19／v20 两文件。
--
-- 改动（两处，除此之外函数体与 v19 逐字相同）：
-- 1. tcpay_send_packet 的发包流水：kind='gift' 时记 'gift_out'，
--    其余仍记 'packet_out'——钱包流水里一次礼物送出不再显示成
--    “发出红包”。领取侧早已按 kind 记 'gift_in'，不用动。
-- 2. 每日发出合计（两函数内的 kind in (...) 谓词）都补上
--    'gift_out'：上限是“转账＋红包合计”，礼物改记新 kind 后若不
--    补这一项，礼物会绕过每日 5000 上限。
-- CREATE OR REPLACE 不改函数的属主与授权，revoke／grant 行照
-- v19 原样重申一遍；客户端流水映射已在 v2.3.26 加好 "gift_out"。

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
     and kind in ('transfer_out', 'packet_out', 'gift_out')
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
     and kind in ('transfer_out', 'packet_out', 'gift_out')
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
    (v_uid, -p_total, v_bal, case when p_kind = 'gift' then 'gift_out' else 'packet_out' end, v_id,
     case when p_scope = 'dm' then p_peer_or_group end,
     p_blessing, p_client_token);
  return jsonb_build_object('packet_id', v_id, 'expires_at', v_expires);
end;
$$;
revoke all on function public.tcpay_send_packet(text, uuid, text, bigint, int, text, text, uuid) from public, anon;
grant execute on function public.tcpay_send_packet(text, uuid, text, bigint, int, text, text, uuid) to authenticated;

-- ---------- 验证（只读；跑完后在 SQL Editor 里执行） ----------
-- 两个函数体都含 gift_out：
-- select count(*) from pg_proc where proname in ('tcpay_transfer','tcpay_send_packet')
--   and pg_get_functiondef(oid) like '%gift_out%';  -- 期望 2
-- 执行权限仍在：
-- select has_function_privilege('authenticated', 'public.tcpay_transfer(uuid, bigint, text, uuid)', 'execute');  -- 期望 true
-- select has_function_privilege('authenticated', 'public.tcpay_send_packet(text, uuid, text, bigint, int, text, text, uuid)', 'execute');  -- 期望 true
