-- TuxunChat schema v8：個人主頁說明 bio（v2.1.0，設計卡 §23.3）
--
-- 站長 2026-12-01 晚批准加料：個人主頁加一句「主頁說明」
-- （個性簽名），顯示在我的二維碼頁與好友資料頁的暱稱下面。
--
-- 本文件冪等、可重複運行，只在 v7 之上增量，不動 v1–v7 已跑內容：
-- 1. profiles 加 bio 欄：text、可空（沒寫說明就是 NULL，
-- App 側空就不顯示那一行）。
-- 2. 長度約束：bio 至多 60 字（App 側同卡 60 並即時計數，
-- 這裡是兜底防線）。NOT VALID：只管之後的寫入，
-- 不回頭卡存量行。
-- 3. 列級授權：SELECT 給 authenticated（好友資料頁要讀對方
-- 的說明）；UPDATE 給 authenticated（改自己的）——行級
-- 仍由既有 RLS own-row 策略把關，只能改自己那一行。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。
-- 注意：本文件沒跑之前，App 讀資料不受影響（缺欄位按空處理），
-- 只是存說明會被 App 提示「伺服器還差一步」。

-- ---------- 1. 新欄位 ----------
alter table public.profiles
add column if not exists bio text;

-- ---------- 2. 長度約束（drop 再 add，仍 NOT VALID） ----------
alter table public.profiles
drop constraint if exists profiles_bio_length;

alter table public.profiles
add constraint profiles_bio_length
check (bio is null or char_length(bio) <= 60) not valid;

-- ---------- 3. 列級授權 ----------
grant select (bio) on public.profiles to authenticated;
grant update (bio) on public.profiles to authenticated;

-- ---------- 驗證查詢（跑完對一眼） ----------
-- (a) 新欄位在位：應回一行，data_type 為 text。
-- select column_name, data_type
-- from information_schema.columns
-- where table_schema = 'public' and table_name = 'profiles'
-- and column_name = 'bio';
-- (b) 授權在位：應回兩行（SELECT 與 UPDATE）。
-- select privilege_type
-- from information_schema.column_privileges
-- where table_schema = 'public' and table_name = 'profiles'
-- and column_name = 'bio' and grantee = 'authenticated'
-- order by privilege_type;
