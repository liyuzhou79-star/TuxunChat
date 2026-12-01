-- TuxunChat schema v13：審計 AUDIT-203 中低危的後台收口
-- （v2.2.2，設計卡 §33.7）
--
-- 本文件冪等、可重複運行，只在 v1–v12 之上增量，不動已跑內容。
-- 全部是「收緊型」改動：未跑之前 App 照常運行（維持 v12 的口徑），
-- 跑通之後各條守衛自動生效，不用再發新版。
--
-- §1 S3：friendships_delete 政策——status='blocked' 的行只許
--     addressee（被申請方，即拉黑動作的承載方）刪除，被拉黑的
--     requester 不能再靠刪行把拉黑狀態一筆勾銷。
-- §2 S4：group_members 新增 BEFORE INSERT 觸發器——API 上下文
--     插入成員行時強制 muted_until=null、nickname=''，堵「邀請
--     時自帶禁言/群暱稱」的越權寫法。App 建群/邀請本就傳默認
--     值（已核代碼），此守衛對現行流程透明。
-- §3 S10：group_members_insert 政策——owner 角色的行只許寫
--     自己（user_id = auth.uid()），堵群主給他人寫 owner 行。
-- §4 S5：group_keys_insert 政策——key_version 不得超過群內現
--     有最大版本 + 1，堵離群成員偽造高版本密鑰行污染版本線。
-- §5 S8（部分）：moments_insert 政策——image_paths 每一項與
--     video_path 必須以作者自己的 uid 為路徑前綴（App 上傳路
--     徑本就是 <uid>/<uuid>，已核透明），堵「引用他人路徑冒充
--     自己動態圖」。朋友圈桶的讀取不看 visibility 一項屬產品
--     口徑（文件名隨機不可猜），不在本文件處理，留帳待拍板。
-- §6 S6：guard_profiles_tchat_id 按 v9 版重寫一個分支——舊版
--     把「old 值等於用戶名本身」永遠當作未正式設定，於是
--     「改回用戶名 → 立刻再改新名」可以無限繞過每月一次的限
--     制。新版：豁免只認從未落過戳（tchat_id_changed_at 為
--     空）；落過戳的，即使 old 值是用戶名也走月限判定＋落戳。
--     首次正式設定仍不計次，口徑不變。
-- §7 S17：guard_messages_update 加一條——recalled_at 未變時，
--     發方（auth.uid() = sender 且 <> recipient，自聊除外）不
--     得改 delivered_at / read_at，堵發方偽造回執。
-- §8 S9：messages / group_messages 各加 BEFORE INSERT 守衛
--     ——API 上下文內 created_at 與 now() 偏差超過 5 分鐘（或
--     為空）強制覆寫為 now()，堵偽造時間戳插隊時間線。
-- §9 S11：redeem_invite_code 加「已激活直接 return false」
--     （舊版對已激活者仍會把碼的 used_at 打戳），並補 revoke
--     execute from public, anon（v4 只做了 grant，默認的
--     PUBLIC 執行權從未收回，anon 可匿名打戳）。
-- §10 S7：輔助函數與群管理 RPC 的 execute 權限衛生——統一
--     revoke from public, anon，缺 authenticated 授權的補
--     grant。這些函數被 RLS 政策與 security definer 函數內部
--     調用：政策以調用者身份求值（authenticated 保留授權不
--     受影響），definer 內部調用走函數所有者權限，亦不受影響。
-- §11 S12：delete_my_account 加最近登錄窗口——auth.users 的
--     last_sign_in_at 早於 now() - 15 分鐘即拒絕。App 註銷流
--     程本就先用密碼重新登錄再調 RPC（已核代碼），窗口內必
--     過；被盜的會話單獨調 RPC 則會被擋下。
-- §12 S15（部分）：admin_create_invite_codes 改用
--     gen_random_bytes（pgcrypto）生成隨機源、碼長 6 → 8 位
--     （'TC-' 前綴不變，存量未用碼照常可兌）。redeem 內的失
--     敗計數限流需要新表，不在本文件，留帳。
-- §13 S14：用戶名大小寫不敏感唯一——先查 lower(username) 有
--     無存量重複：無重複才建唯一索引，有重複只 raise notice
--     跳過（不讓升級腳本把站長擋在門外，清理後重跑即可）。

-- ---------- §1 S3：拉黑行只許 addressee 刪 ----------
drop policy if exists "friendships_delete" on public.friendships;
create policy "friendships_delete" on public.friendships
  for delete to authenticated
  using (
    (requester_id = auth.uid() or addressee_id = auth.uid())
    and (status <> 'blocked' or addressee_id = auth.uid())
  );

-- ---------- §2 S4：成員行插入默認值守衛 ----------
create or replace function public.guard_group_members_insert_defaults()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    new.muted_until := null;
    new.nickname := '';
  end if;
  return new;
end;
$$;

drop trigger if exists group_members_insert_defaults_guard on public.group_members;
create trigger group_members_insert_defaults_guard
  before insert on public.group_members
  for each row execute function public.guard_group_members_insert_defaults();

-- ---------- §3 S10：owner 行只許寫自己 ----------
drop policy if exists "group_members_insert" on public.group_members;
create policy "group_members_insert" on public.group_members
  for insert to authenticated
  with check (
    (
      exists (
        select 1 from public.groups g
         where g.id = group_id and g.owner_id = auth.uid()
      )
      or public.is_group_member(group_id)
    )
    and (
      role = 'member'
      or exists (
        select 1 from public.groups g
         where g.id = group_id and g.owner_id = auth.uid()
      )
    )
    and (role <> 'owner' or user_id = auth.uid())
  );

-- ---------- §4 S5：密鑰版本上限 ----------
drop policy if exists "group_keys_insert" on public.group_keys;
create policy "group_keys_insert" on public.group_keys
  for insert to authenticated
  with check (
    wrapped_by = auth.uid()
    and public.is_group_member(group_id)
    and exists (
      select 1 from public.group_members gm
       where gm.group_id = group_keys.group_id
         and gm.user_id = group_keys.user_id
    )
    and key_version <= coalesce(
      (
        select max(gk.key_version)
          from public.group_keys gk
         where gk.group_id = group_keys.group_id
      ),
      0
    ) + 1
  );

-- ---------- §5 S8（部分）：動態媒體路徑歸屬 ----------
drop policy if exists "moments_insert" on public.moments;
create policy "moments_insert" on public.moments
  for insert to authenticated
  with check (
    author_id = auth.uid()
    and not exists (
      select 1 from unnest(coalesce(image_paths, '{}')) as p
       where p not like auth.uid()::text || '/%'
    )
    and (video_path is null or video_path like auth.uid()::text || '/%')
  );

-- ---------- §6 S6：TChatID 月限豁免收口 ----------
-- 與 v9 同結構，只改豁免分支（見文件頭 §6 說明）。
create or replace function public.guard_profiles_tchat_id()
returns trigger
language plpgsql
as $$
begin
if auth.uid() is not null
and new.tchat_id is distinct from old.tchat_id then
if new.tchat_id is null
or new.tchat_id !~ '^[A-Za-z0-9]{1,16}$' then
raise exception 'tchat_id format invalid';
end if;
-- 離開一個正式 ID：月限判定＋落戳（v9 原口徑）。
if old.tchat_id is not null and old.tchat_id <> old.username then
if old.tchat_id_changed_at is not null
and old.tchat_id_changed_at > now() - interval '1 month' then
raise exception 'tchat_id can be changed once a month';
end if;
new.tchat_id_changed_at := now();
-- v13 新增：old 值是空或用戶名本身、但曾經落過戳——曾經正式
-- 改過名的人不許再走豁免，同樣月限判定＋落戳。
elsif old.tchat_id_changed_at is not null then
if old.tchat_id_changed_at > now() - interval '1 month' then
raise exception 'tchat_id can be changed once a month';
end if;
new.tchat_id_changed_at := now();
end if;
-- 其餘情形＝首次正式設定：不計次、不落戳（口徑不變）。
end if;
return new;
end;
$$;

-- ---------- §7 S17：發方不得改回執 ----------
-- 與 v6 同結構，只加最後一段回執條款。
create or replace function public.guard_messages_update()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.id <> old.id
       or new.sender_id <> old.sender_id
       or new.recipient_id <> old.recipient_id
       or new.ciphertext <> old.ciphertext
       or new.msg_type <> old.msg_type
       or new.created_at <> old.created_at then
      raise exception 'message identity columns are immutable';
    end if;
    if new.recalled_at is distinct from old.recalled_at then
      if auth.uid() <> old.sender_id
         or old.recalled_at is not null
         or new.recalled_at is null
         or new.recalled_at > old.created_at + interval '2 minutes'
         or now() > old.created_at + interval '2 minutes' then
        raise exception 'recall is only allowed by the sender within 2 minutes';
      end if;
      -- 撤回时不许顺带改回执
      if new.delivered_at is distinct from old.delivered_at
         or new.read_at is distinct from old.read_at then
        raise exception 'recall may not change receipts';
      end if;
    end if;
    -- v13（S17）：未撤回時，發方不得改回執（自聊除外——自聊里
    -- 發方同時是收方，回執本就該由自己打）。
    if new.recalled_at is not distinct from old.recalled_at
       and auth.uid() = old.sender_id
       and auth.uid() <> old.recipient_id then
      if new.delivered_at is distinct from old.delivered_at
         or new.read_at is distinct from old.read_at then
        raise exception 'sender may not change receipts';
      end if;
    end if;
  end if;
  return new;
end;
$$;

-- ---------- §8 S9：created_at 時間窗守衛 ----------
create or replace function public.guard_created_at_window()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null then
    if new.created_at is null
       or new.created_at < now() - interval '5 minutes'
       or new.created_at > now() + interval '5 minutes' then
      new.created_at := now();
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists messages_created_at_guard on public.messages;
create trigger messages_created_at_guard
  before insert on public.messages
  for each row execute function public.guard_created_at_window();

drop trigger if exists group_messages_created_at_guard on public.group_messages;
create trigger group_messages_created_at_guard
  before insert on public.group_messages
  for each row execute function public.guard_created_at_window();

-- ---------- §9 S11：redeem 已激活短路＋收回 anon 執行權 ----------
create or replace function public.redeem_invite_code(p_code text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_used_by uuid;
begin
  -- v13：已激活的帳號直接回 false，且不給任何碼打戳。
  if exists (
    select 1 from public.profiles
     where id = auth.uid() and activated
  ) then
    return false;
  end if;
  select used_by into v_used_by
    from public.invite_codes
   where code = p_code
   for update;
  if not found or v_used_by is not null then
    return false;
  end if;
  update public.invite_codes
     set used_by = auth.uid(), used_at = now()
   where code = p_code;
  update public.profiles
     set activated = true
   where id = auth.uid();
  return true;
end;
$$;

revoke execute on function public.redeem_invite_code(text) from public, anon;
grant execute on function public.redeem_invite_code(text) to authenticated;

-- ---------- §10 S7：函數執行權限衛生 ----------
revoke execute on function public.is_group_member(uuid) from public, anon;
grant execute on function public.is_group_member(uuid) to authenticated;
revoke execute on function public.is_app_admin(uuid) from public, anon;
grant execute on function public.is_app_admin(uuid) to authenticated;
revoke execute on function public.group_member_role(uuid, uuid) from public, anon;
grant execute on function public.group_member_role(uuid, uuid) to authenticated;
revoke execute on function public.group_can_post(uuid) from public, anon;
grant execute on function public.group_can_post(uuid) to authenticated;
revoke execute on function public.group_set_member_role(uuid, uuid, text) from public, anon;
revoke execute on function public.group_set_member_mute(uuid, uuid, timestamptz) from public, anon;
revoke execute on function public.group_set_all_muted(uuid, boolean) from public, anon;
revoke execute on function public.group_transfer_ownership(uuid, uuid) from public, anon;
revoke execute on function public.admin_am_i() from public, anon;

-- ---------- §11 S12：註銷要最近登錄 ----------
create or replace function public.delete_my_account()
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_uid uuid := auth.uid();
  v_last_sign_in timestamptz;
begin
  if v_uid is null then
    raise exception 'not signed in';
  end if;
  -- v13：光持有會話不夠——最近 15 分鐘內必須有一次密碼登錄
  -- （App 的註銷流程本就先驗密碼再調本函數）。
  select last_sign_in_at into v_last_sign_in
    from auth.users
   where id = v_uid;
  if v_last_sign_in is null
     or v_last_sign_in < now() - interval '15 minutes' then
    raise exception 'recent login required';
  end if;
  delete from auth.users where id = v_uid;
end;
$$;

-- ---------- §12 S15（部分）：邀請碼隨機源 ----------
create or replace function public.admin_create_invite_codes(
  p_count int,
  p_note text default ''
)
returns setof text
language plpgsql
security definer
set search_path = public
as $$
declare
  v_alphabet constant text := 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
  v_code text;
  v_bytes bytea;
  v_made int := 0;
  v_guard int := 0;
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  if p_count is null or p_count < 1 or p_count > 50 then
    raise exception 'count must be between 1 and 50';
  end if;
  while v_made < p_count and v_guard < p_count * 30 loop
    v_guard := v_guard + 1;
    -- v13：隨機源換成 pgcrypto 的 gen_random_bytes（舊版用
    -- random()，可預測性差），碼長 6 → 8 位。
    v_bytes := extensions.gen_random_bytes(8);
    v_code := 'TC-' || (
      select string_agg(
               substr(
                 v_alphabet,
                 1 + (get_byte(v_bytes, g - 1) % length(v_alphabet)),
                 1
               ),
               ''
             )
        from generate_series(1, 8) as g
    );
    begin
      insert into public.invite_codes (code, note, created_by)
      values (v_code, coalesce(p_note, ''), auth.uid());
      v_made := v_made + 1;
      return next v_code;
    exception when unique_violation then
      -- 撞码了，重掷一个。
      null;
    end;
  end loop;
  return;
end;
$$;

-- ---------- §13 S14：用戶名大小寫唯一（守衛式） ----------
do $$
begin
  if exists (
    select 1
      from public.profiles
     group by lower(username)
    having count(*) > 1
  ) then
    raise notice 'profiles has case-insensitive username duplicates; unique index skipped — clean up and re-run v13';
  else
    create unique index if not exists profiles_username_lower_key
      on public.profiles (lower(username));
  end if;
end;
$$;

-- ---------- 驗證查詢（跑完對一眼） ----------
-- 1) 政策應回 4 行：friendships_delete / group_members_insert /
--    group_keys_insert / moments_insert 各一行。
-- select policyname from pg_policies
--  where schemaname = 'public'
--    and policyname in ('friendships_delete', 'group_members_insert',
--                       'group_keys_insert', 'moments_insert')
--  order by policyname;
-- 2) 觸發器應回 3 行：group_members_insert_defaults_guard /
--    messages_created_at_guard / group_messages_created_at_guard。
-- select trigger_name from information_schema.triggers
--  where trigger_name in ('group_members_insert_defaults_guard',
--                         'messages_created_at_guard',
--                         'group_messages_created_at_guard')
--  order by trigger_name;
-- 3) 索引：無存量重複時應回 1 行 profiles_username_lower_key；
--    若後台出了 NOTICE 說有重複，這裡回 0 行屬預期（清理後重跑）。
-- select indexname from pg_indexes
--  where schemaname = 'public'
--    and indexname = 'profiles_username_lower_key';
