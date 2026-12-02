-- TuxunChat schema v16 —— 換鑰授權後的歷史重封（設計卡 §75.7）
--
-- 背景：messages.ciphertext 被 guard_messages_update 釘死為全員不可改
-- （v15 現行守衛，含發方在內），這是對的默認。但 v2.3.18 的「換鑰授權門」
-- 需要一個受控例外：當事人（發方或收方）在授權對方新鑰後，把自己能解開
-- 的歷史行用對方新鑰重新封一份，好讓對方那邊的老消息也恢復可讀。
--
-- 本文件做兩件事：
--   1) 新增 security definer 函數 reshare_message(uuid, text)：只有
--      auth.uid() 是該行的 sender 或 recipient 時才執行，且只改
--      ciphertext 一列；執行前在事務本地打標 app.reshare='on'。
--   2) guard_messages_update 升級：在 v15 全部規則不變的前提下，僅當
--      app.reshare='on' 且更新者是該行當事人時，放行 ciphertext 變更
--      （其餘身份列照舊不可改）。REST 呼叫方無法自行設置這個 GUC
--      （PostgREST 不向 REST 呼叫方開放 set_config），標記只能由本
--      函數在事務內打上，事務結束即失效。
--
-- 信任面：當事人本就能雙向刪除整段對話（v15 wipe_conversation），
-- 替換自己對話內一行的密文不擴大既有權限。
--
-- 授權照 v15 教訓同批帶齊：函數 execute 只給 authenticated，
-- revoke public / anon。跑完用文件末尾的驗證 SQL 自查。

-- ---------- 1. reshare_message RPC ----------

create or replace function public.reshare_message(
  p_message_id uuid,
  p_ciphertext text
)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_rows int;
begin
  if v_uid is null then
    return false;
  end if;
  if p_ciphertext is null or length(p_ciphertext) = 0 then
    return false;
  end if;
  perform set_config('app.reshare', 'on', true);
  update public.messages m
     set ciphertext = p_ciphertext
   where m.id = p_message_id
     and (m.sender_id = v_uid or m.recipient_id = v_uid);
  get diagnostics v_rows = row_count;
  return v_rows > 0;
end;
$$;

revoke all on function public.reshare_message(uuid, text) from public, anon;
grant execute on function public.reshare_message(uuid, text) to authenticated;

-- ---------- 2. guard_messages_update 升級（v15 規則 + reshare 例外） ----------

create or replace function public.guard_messages_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.id <> old.id
       or new.sender_id <> old.sender_id
       or new.recipient_id <> old.recipient_id
       or new.msg_type <> old.msg_type
       or new.created_at <> old.created_at then
      raise exception 'message identity columns are immutable';
    end if;
    if new.ciphertext <> old.ciphertext then
      -- 唯一例外：reshare_message 在事務內打標，且更新者須為當事人。
      if coalesce(current_setting('app.reshare', true), '') <> 'on'
         or (auth.uid() <> old.sender_id and auth.uid() <> old.recipient_id) then
        raise exception 'message identity columns are immutable';
      end if;
    end if;
    if new.recalled_at is distinct from old.recalled_at then
      if auth.uid() <> old.sender_id
         or old.recalled_at is not null
         or new.recalled_at is null then
        raise exception 'recall is only allowed by the sender';
      end if;
      if new.delivered_at is distinct from old.delivered_at
         or new.read_at is distinct from old.read_at then
        raise exception 'recall may not change receipts';
      end if;
    elsif new.recall_note is distinct from old.recall_note then
      raise exception 'recall note may only be set together with a recall';
    end if;
  end if;
  return new;
end;
$$;

-- ---------- 3. 跑後驗證（應回的結果寫在每條後面） ----------
--
-- select has_function_privilege('authenticated',
--          'public.reshare_message(uuid, text)', 'execute');
--   → true
-- select has_function_privilege('anon',
--          'public.reshare_message(uuid, text)', 'execute');
--   → false
-- select proname, prosecdef from pg_proc
--  where proname = 'reshare_message';
--   → 1 行，prosecdef = true
-- select tgname from pg_trigger where tgname = 'messages_update_guard';
--   → 1 行（守衛觸發器仍在，函數體已被本文件替換）
