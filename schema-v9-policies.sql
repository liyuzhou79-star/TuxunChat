-- TuxunChat schema v9：登入支持用戶ID＋用戶ID字符集收窄＋審計 S1/S2 收口
-- （v2.1.1，設計卡 §24）
--
-- 站長 2026-12-02 凌晨親定兩條新規矩：
-- (a) 用戶ID（TChatID）只許大寫字母、小寫字母、阿拉伯數字，
-- 長度仍 1–16（下劃線/短橫線不再許新值）；存量不合規 ID
-- （如 _0001）顯示與使用不受影響、不得因此報錯，只是下次
-- 改名必須合新規。
-- (b) 登入支持輸入用戶ID，且改完即生效——每次登入實時查庫
-- 解析，不許緩存映射。
--
-- 本文件冪等、可重複運行，只在 v1–v8 之上增量，不動已跑內容：
-- §1 用戶ID字符集（對應站長新規矩 (a)）：
-- 守衛觸發器 guard_profiles_tchat_id 換嚴格正則
-- ^[A-Za-z0-9]{1,16}$——觸發器只在 tchat_id 本身變化時動手，
-- 存量值不改就不碰。
-- ⚠️ 表級 CHECK 約束，維持 v7 的
-- ^[A-Za-z0-9_-]{1,16}$（drop 再 add、仍 NOT VALID）：
-- Postgres 對任何 UPDATE 都會整行復檢 CHECK 約束，收緊到
-- 嚴格正則會讓存量不合規帳號（如 _0001）連改暱稱、頭像、
-- 主頁說明都被 23514 擋下——v6 當年 'Tuxun' 一行就是這樣
-- 被整行復檢連坐的（v2.0.3 檢查點有案底），直接違反站長
-- 「存量不得因此報錯」的口徑。新值的字符集由觸發器（改名
-- 路徑）＋§3 的 INSERT 策略（新建行路徑）雙路把關，無漏。
-- §2 審計 AUDIT-203 的 S1：friendships 的 INSERT 策略只驗了
-- requester_id = auth.uid()，不限 status，登入用戶可直接
-- 插入 status='accepted' 的行繞過對方同意（AUDIT-191 A2
-- 當年只堵了 UPDATE 路徑）。收緊：with check 加
-- status = 'pending'——好友申請只能以待同意狀態插入，
-- 同意仍走既有 UPDATE 路徑與 v5 守衛。
-- §3 審計 AUDIT-203 的 S2：profiles 的 INSERT 策略只驗了
-- id = auth.uid()，不限 activated，新用戶可直接插入
-- activated=true 的資料行繞過邀請碼制（AUDIT-191 A3 的
-- INSERT 路徑殘餘）。收緊：with check 加 activated = false
-- ——激活只能走 redeem_invite_code 的 security definer
-- 更新路徑；同時新行 tchat_id 必須合嚴格正則或為空
-- （§1 的新建行把關）。App 的註冊插入體本就不帶
-- activated 與 tchat_id 兩欄（走列默認 false / NULL），
-- 現行註冊流程不受影響。
-- §4 登入解析 RPC（對應站長新規矩 (b)）：未登入狀態下
-- profiles 表被 RLS 擋住、 anon 讀不到，所以解析必須走
-- security definer 函數。resolve_login_id 只做登入解析
-- 一件事：入參按 lower() 同時匹配 username 或 tchat_id
-- （tchat_id 有 lower() 唯一索引，不會撞車；用戶名命中
-- 優先），命中只回真實 username 一個欄位，未命中回 null。
-- execute 只授 anon 與 authenticated，先 revoke public。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。未跑前 App 按降級口徑
-- 運行：登入解析調不通就把輸入當用戶名照舊登入，其餘功能
-- 不受影響；跑通後用戶ID登入自動生效，不用再發新版。

-- ---------- §1 用戶ID字符集：守衛觸發器換嚴格正則 ----------
-- 與 v7 同結構（按月改名＋正式改名打戳），只換格式正則。
-- 只在 API 上下文（auth.uid() 非空）生效；後台 SQL 直接改數
-- 不受此限（同 v6/v7 口徑）。tchat_id 沒變的更新不歸它管，
-- 所以存量不合規 ID 的帳號改其他欄位完全不受影響。
create or replace function public.guard_profiles_tchat_id()
returns trigger
language plpgsql
as $$
begin
if auth.uid() is not null
and new.tchat_id is distinct from old.tchat_id then
if new.tchat_id is null
or new.tchat_id!~ '^[A-Za-z0-9]{1,16}$' then
raise exception 'tchat_id format invalid';
end if;
-- 未正式設定（空、或還是用戶名本身）：隨時可設，不計次。
if old.tchat_id is not null and old.tchat_id <> old.username then
if old.tchat_id_changed_at is not null
and old.tchat_id_changed_at > now() - interval '1 month' then
raise exception 'tchat_id can be changed once a month';
end if;
-- 正式改名落戳：下一個月的倒計時從這一刻算。
new.tchat_id_changed_at:= now();
end if;
end if;
return new;
end;
$$;

drop trigger if exists profiles_tchat_id_guard on public.profiles;
create trigger profiles_tchat_id_guard
before update on public.profiles
for each row execute function public.guard_profiles_tchat_id();

-- 表級約束維持 v7 正則（理由見文件頭 §1 的 ⚠️）：drop 再 add
-- 保證在位且定義與 v7 一致，仍 NOT VALID、存量不回頭掃。
alter table public.profiles
drop constraint if exists profiles_tchat_id_format;

alter table public.profiles
add constraint profiles_tchat_id_format
check (tchat_id ~ '^[A-Za-z0-9_-]{1,16}$') not valid;

-- ---------- §2 審計 S1：friendships INSERT 只能待同意 ----------
drop policy if exists "friendships_insert" on public.friendships;
create policy "friendships_insert" on public.friendships
for insert to authenticated
with check (requester_id = auth.uid() and status = 'pending');

-- ---------- §3 審計 S2：profiles INSERT 不許自帶激活 ----------
drop policy if exists "profiles_insert_own" on public.profiles;
create policy "profiles_insert_own" on public.profiles
for insert to authenticated
with check (
id = auth.uid()
and activated = false
and (tchat_id is null or tchat_id ~ '^[A-Za-z0-9]{1,16}$')
);

-- ---------- §4 登入解析 RPC（只回 username 一個欄位） ----------
create or replace function public.resolve_login_id(p_id text)
returns text
language sql
security definer
set search_path = public
stable
as $$
select username
from public.profiles
where lower(username) = lower(p_id)
or lower(tchat_id) = lower(p_id)
order by (lower(username) = lower(p_id)) desc
limit 1
$$;

revoke all on function public.resolve_login_id(text) from public;
grant execute on function public.resolve_login_id(text) to anon, authenticated;

-- ---------- 驗證查詢（跑完對一眼） ----------
-- (a) S1：friendships_insert 的 with_check 應含 status = 'pending'。
-- select policyname, with_check from pg_policies
-- where schemaname = 'public' and tablename = 'friendships'
-- and policyname = 'friendships_insert';
-- (b) S2：profiles_insert_own 的 with_check 應含 activated = false。
-- select policyname, with_check from pg_policies
-- where schemaname = 'public' and tablename = 'profiles'
-- and policyname = 'profiles_insert_own';
-- (c) 約束仍是 v7 正則（故意不收緊，見文件頭）：定義含 {1,16} 與 _-。
-- select conname, pg_get_constraintdef(oid) from pg_constraint
-- where conrelid = 'public.profiles'::regclass
-- and conname = 'profiles_tchat_id_format';
-- (d) 解析函數在位且可執行（用站長帳號的用戶名試，應回該用戶名；
-- 用一個已改名的用戶ID試，應回其真實用戶名；亂填應回 null）。
-- select public.resolve_login_id('Tuxun');
