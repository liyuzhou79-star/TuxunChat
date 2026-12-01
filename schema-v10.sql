-- TuxunChat schema v10：拍一拍後綴＋好友朋友圈權限（v2.1.5，設計卡 §29）
--
-- 本文件冪等、可重複運行，只在 v9 之上增量，不動 v1–v9 已跑內容：
-- 1. profiles 加 pat_suffix 欄：拍一拍後綴（text、可空，沒設就是
--    NULL，拍一拍顯示照舊）。長度約束至多 16 字（App 側 PatRules
--    同卡 16 並即時攔，CHECK 是兜底防線）。NOT VALID：只管之後
--    的寫入，不回頭卡存量行。
-- 2. friendships 加四個朋友圈權限布林欄（boolean not null
--    default false，存量行自動 false＝不攔、與舊行為一致）：
--    - moments_block_by_requester / moments_block_by_addressee：
--      「不讓對方看我的朋友圈」，由 requester／addressee 各自
--      設自己那一欄，攔的是對方看自己的動態。
--    - moments_hide_by_requester / moments_hide_by_addressee：
--      「不看他的朋友圈」，由 requester／addressee 各自設自己
--      那一欄，濾的是自己 feed 里的對方動態。
--    過濾在本版是客戶端裝配層執行（MomentsLogic.buildFeed），
--    moments 表的 RLS 選擇政策本版不動；這四欄就是日後把同一
--    條件下沉進政策、升級成伺服器強攔時的數據地基。
-- 3. 列級授權：pat_suffix 的 SELECT/UPDATE 給 authenticated
--    （好友資料要讀對方後綴靠 SELECT，改自己的靠 UPDATE，行級
--    仍由既有 RLS own-row 策略把關）；四個權限欄同理（讀靠雙方
--    都要讀同一行標記，寫仍受既有 friendships 行級策略把關：
--    只有關係雙方能改這一行）。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。
-- 注意：本文件沒跑之前，App 讀資料不受影響（缺欄位按未設置
-- 處理），只是存拍一拍後綴／存朋友權限會被 App 提示「伺服器
-- 還差一步」。

-- ---------- 1. 拍一拍後綴欄位 ----------
alter table public.profiles
add column if not exists pat_suffix text;

-- ---------- 2. 後綴長度約束（drop 再 add，仍 NOT VALID） ----------
alter table public.profiles
drop constraint if exists profiles_pat_suffix_length;

alter table public.profiles
add constraint profiles_pat_suffix_length
check (pat_suffix is null or char_length(pat_suffix) <= 16) not valid;

-- ---------- 3. 好友朋友圈權限四欄 ----------
alter table public.friendships
add column if not exists moments_block_by_requester boolean not null default false;

alter table public.friendships
add column if not exists moments_block_by_addressee boolean not null default false;

alter table public.friendships
add column if not exists moments_hide_by_requester boolean not null default false;

alter table public.friendships
add column if not exists moments_hide_by_addressee boolean not null default false;

-- ---------- 4. 列級授權 ----------
grant select (pat_suffix) on public.profiles to authenticated;
grant update (pat_suffix) on public.profiles to authenticated;

grant select (
    moments_block_by_requester,
    moments_block_by_addressee,
    moments_hide_by_requester,
    moments_hide_by_addressee
) on public.friendships to authenticated;
grant update (
    moments_block_by_requester,
    moments_block_by_addressee,
    moments_hide_by_requester,
    moments_hide_by_addressee
) on public.friendships to authenticated;

-- ---------- 驗證查詢（跑完對一眼） ----------
-- (a) 新欄位在位：應回 5 行（profiles 1 行 text、friendships 4 行 boolean）。
-- select table_name, column_name, data_type
-- from information_schema.columns
-- where table_schema = 'public'
-- and ((table_name = 'profiles' and column_name = 'pat_suffix')
--   or (table_name = 'friendships' and column_name like 'moments_%'))
-- order by table_name, column_name;
-- (b) 授權在位：profiles 應回 2 行、friendships 應回 8 行。
-- select table_name, column_name, privilege_type
-- from information_schema.column_privileges
-- where table_schema = 'public' and grantee = 'authenticated'
-- and ((table_name = 'profiles' and column_name = 'pat_suffix')
--   or (table_name = 'friendships' and column_name like 'moments_%'))
-- order by table_name, column_name, privilege_type;
