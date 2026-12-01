-- TuxunChat schema v7：TChatID 新規矩（v2.0.3，設計卡 §21）
--
-- 站長 2026-12-01 晚親定：TChatID 就是一個用戶名——長度 1–16 位，
-- 字母／數字／下劃線／短橫線，數字開頭也可以；改名規矩由「只能
-- 改一次」改成「一個月改一次」。
--
-- 本文件冪等、可重複運行，只在 v6 之上增量，不動 v1–v6 已跑內容：
--   1. profiles 加 tchat_id_changed_at（上次正式改名的時刻）。
--   2. 格式約束換新正則：先 drop 舊的再 add 新的，仍 NOT VALID
--      （只管之後的寫入，不回頭卡存量行）。
--   3. 守衛觸發器換按月版：old 為 NULL 或等於用戶名視為未正式
--      設定、放行且不計次；否則上次改名滿一個月才放行；正式
--      改名成功時在觸發器里把 tchat_id_changed_at 打上 now()。
--   4. 存量回填：tchat_id 為 NULL 且用戶名合新格式的行，
--      回填 tchat_id = 用戶名（例：用戶名 hhh 的行變成 'hhh'）。
--      順序必須在第 2 步之後——舊約束下 'hhh' 這類短名寫不進去
--      （23514），換了新約束才寫得進。
--   5. 不授權 authenticated 直接改 tchat_id_changed_at：時間戳
--      只許觸發器寫，防客戶端改戳繞過月限（SELECT 不受影響）。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。

-- ---------- 1. 新欄位 ----------
alter table public.profiles
  add column if not exists tchat_id_changed_at timestamptz;

-- ---------- 2. 格式約束換新（drop 再 add，仍 NOT VALID） ----------
alter table public.profiles
  drop constraint if exists profiles_tchat_id_format;

alter table public.profiles
  add constraint profiles_tchat_id_format
  check (tchat_id ~ '^[A-Za-z0-9_-]{1,16}$') not valid;

-- ---------- 3. 守衛觸發器：按月版 ----------
-- 只在 API 上下文（auth.uid() 非空）生效；後台 SQL 直接改數不受
-- 此限（同 v6 口徑）。tchat_id 沒變的更新不歸這個守衛管。
create or replace function public.guard_profiles_tchat_id()
returns trigger
language plpgsql
as $$
begin
  if auth.uid() is not null
     and new.tchat_id is distinct from old.tchat_id then
    if new.tchat_id is null
       or new.tchat_id !~ '^[A-Za-z0-9_-]{1,16}$' then
      raise exception 'tchat_id format invalid';
    end if;
    -- 未正式設定（空、或還是用戶名本身）：隨時可設，不計次。
    if old.tchat_id is not null and old.tchat_id <> old.username then
      if old.tchat_id_changed_at is not null
         and old.tchat_id_changed_at > now() - interval '1 month' then
        raise exception 'tchat_id can be changed once a month';
      end if;
      -- 正式改名落戳：下一個月的倒計時從這一刻算。
      new.tchat_id_changed_at := now();
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists profiles_tchat_id_guard on public.profiles;
create trigger profiles_tchat_id_guard
  before update on public.profiles
  for each row execute function public.guard_profiles_tchat_id();

-- ---------- 4. 存量回填（必須在新約束之後） ----------
update public.profiles
   set tchat_id = username
 where tchat_id is null
   and username ~ '^[A-Za-z0-9_-]{1,16}$';

-- ---------- 5. 讀取授權 ----------
-- App 要讀 tchat_id_changed_at 推算下次可改日期，補授列級 SELECT。
-- 只讀不寫：UPDATE 不授（見文件頭第 5 條），時間戳只許觸發器寫。
grant select (tchat_id_changed_at) on public.profiles to authenticated;

-- ---------- 驗證查詢（跑完對一眼） ----------
-- (a) 新約束在位：應回一行，pg_get_constraintdef 含 {1,16}。
-- select conname, pg_get_constraintdef(oid)
--   from pg_constraint
--  where conrelid = 'public.profiles'::regclass
--    and conname = 'profiles_tchat_id_format';
-- (b) 新欄位在位：應回一行 timestamptz。
-- select column_name, data_type
--   from information_schema.columns
--  where table_schema = 'public' and table_name = 'profiles'
--    and column_name = 'tchat_id_changed_at';
-- (c) 回填結果：tchat_id 仍為 NULL 的行只應剩用戶名不合新格式的。
-- select username, tchat_id, tchat_id_changed_at
--   from public.profiles
--  order by created_at;
