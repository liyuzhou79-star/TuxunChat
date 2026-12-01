-- TuxunChat schema v11：站長菜單（v2.1.6，設計卡 §30）
--
-- 本文件冪等、可重複運行，只在 v10 之上增量，不動 v1–v10 已跑內容：
-- 1. site_config 單行表：全站配置（公告、註冊開關、邀請碼制、
--    功能開關、維護模式、最低版本）。RLS 只開「人人可讀」
--    （配置內容本就全員可見，註冊頁登入前也要讀），不建任何
--    寫政策——寫入只走第 3 節的 security definer 站長函數，
--    函數內先驗站長身份。
-- 2. profiles 加 deactivated 欄（站長停用標記，默認 false）。
--    只授 SELECT 列權限，不授 UPDATE——防被停用的人自己把
--    自己解開（仿 v5 對 activated 的收權口徑）；改值只走
--    admin_set_user_deactivated。
-- 3. 站長 RPC 一組（全 security definer＋函數內查 app_admins）：
--    總覽、用戶列表、停用/恢復、公告、註冊控制、功能開關、
--    維護模式、最低版本。
-- 4. 註冊守衛觸發器（伺服器側真攔）：註冊關閉時 profiles
--    INSERT 直接 raise 'registration closed'；邀請碼制關閉
--    （開放註冊）時新資料行在 AFTER INSERT 自動 activated
--    （走 UPDATE，不受 INSERT 政策 activated=false 的
--    WITH CHECK 管轄；不碰 tchat_id，不觸發 v7 守衛）。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。
-- 注意：本文件沒跑之前，App 全部 fail-soft：站長菜單各頁出
-- 「伺服器還差一步」提示；普通用戶側配置按無限制默認（無
-- 公告、無維護、無強更、功能全開、註冊照舊），停用欄缺失
-- 按未停用處理，不會把任何人誤鎖在門外。

-- ---------- 1. site_config 單行表 ----------
create table if not exists public.site_config (
  id                    int primary key check (id = 1),
  announcement          text not null default '',
  announcement_updated_at timestamptz,
  registration_open     boolean not null default true,
  invite_required       boolean not null default true,
  calls_enabled         boolean not null default true,
  moments_enabled       boolean not null default true,
  groups_enabled        boolean not null default true,
  maintenance           boolean not null default false,
  maintenance_message   text not null default '',
  min_version           text not null default '',
  updated_at            timestamptz not null default now()
);

alter table public.site_config enable row level security;

-- 人人可讀（含未登入：註冊頁要先讀註冊開關）。
drop policy if exists "site_config_read" on public.site_config;
create policy "site_config_read" on public.site_config
  for select to anon, authenticated using (true);
-- 不建 insert/update/delete 政策：任何人都不能直寫這張表，
-- 寫入只走第 3 節的站長函數（security definer 繞行級規則，
-- 但函數內先驗 app_admins）。

grant select on public.site_config to anon, authenticated;

-- 種子行：只有一行，id 恆 1；重複跑不覆蓋站長已改的值。
insert into public.site_config (id) values (1)
on conflict (id) do nothing;

-- ---------- 2. profiles 停用欄 ----------
alter table public.profiles
add column if not exists deactivated boolean not null default false;

-- 只讀不寫：UPDATE 不授（見文件頭第 2 條）。
grant select (deactivated) on public.profiles to authenticated;

-- ---------- 3. 站長 RPC（security definer＋函數內驗站長） ----------

-- 數據總覽：全部真 count/sum，查不到的項不存在編數空間。
create or replace function public.admin_overview()
returns table (
  users_total bigint,
  users_activated bigint,
  codes_unused bigint,
  codes_used bigint,
  db_bytes bigint,
  storage_bytes bigint
)
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  return query
    select
      (select count(*) from public.profiles),
      (select count(*) from public.profiles where activated),
      (select count(*) from public.invite_codes where used_by is null),
      (select count(*) from public.invite_codes where used_by is not null),
      pg_database_size(current_database()),
      coalesce(
        (select sum((metadata->>'size')::bigint) from storage.objects), 0);
end;
$$;

-- 用戶列表：新註冊在前，上限由參數卡（1–500）。
create or replace function public.admin_list_users(p_limit int default 200)
returns table (
  id uuid,
  username text,
  display_name text,
  tchat_id text,
  activated boolean,
  deactivated boolean,
  created_at timestamptz
)
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  return query
    select p.id, p.username, p.display_name, p.tchat_id,
           p.activated, p.deactivated, p.created_at
      from public.profiles p
     order by p.created_at desc
     limit greatest(1, least(coalesce(p_limit, 200), 500));
end;
$$;

-- 停用/恢復一個帳號：只改 profiles.deactivated 標記（App 端
-- 門控攔截）。拒絕停用自己，防站長手滑把自己鎖在門外。
-- 返回改完的標記值。
create or replace function public.admin_set_user_deactivated(
  p_user uuid,
  p_deactivated boolean
)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_now boolean;
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  if p_user = auth.uid() then
    raise exception 'cannot deactivate yourself';
  end if;
  update public.profiles
     set deactivated = coalesce(p_deactivated, false)
   where id = p_user
  returning deactivated into v_now;
  if not found then
    raise exception 'user not found';
  end if;
  return v_now;
end;
$$;

-- 全站公告：空字串＝撤下。長度上限與 App 同卡 500 字。
create or replace function public.admin_set_announcement(p_text text)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  if char_length(coalesce(p_text, '')) > 500 then
    raise exception 'announcement too long';
  end if;
  update public.site_config
     set announcement = coalesce(p_text, ''),
         announcement_updated_at = now(),
         updated_at = now()
   where id = 1;
end;
$$;

-- 註冊控制：總開關＋邀請碼制。真攔截在第 4 節觸發器。
create or replace function public.admin_set_registration(
  p_open boolean,
  p_invite_required boolean
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  update public.site_config
     set registration_open = coalesce(p_open, true),
         invite_required = coalesce(p_invite_required, true),
         updated_at = now()
   where id = 1;
end;
$$;

-- 功能開關：通話／朋友圈／建群（App 端門控，管入口與發起）。
create or replace function public.admin_set_feature_flags(
  p_calls boolean,
  p_moments boolean,
  p_groups boolean
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  update public.site_config
     set calls_enabled = coalesce(p_calls, true),
         moments_enabled = coalesce(p_moments, true),
         groups_enabled = coalesce(p_groups, true),
         updated_at = now()
   where id = 1;
end;
$$;

-- 維護模式：開關＋自訂文案（文案上限 300 字）。
create or replace function public.admin_set_maintenance(
  p_on boolean,
  p_message text
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  if char_length(coalesce(p_message, '')) > 300 then
    raise exception 'maintenance message too long';
  end if;
  update public.site_config
     set maintenance = coalesce(p_on, false),
         maintenance_message = coalesce(p_message, ''),
         updated_at = now()
   where id = 1;
end;
$$;

-- 最低版本（強更線）：空字串＝撤除。格式在此先卡一道。
create or replace function public.admin_set_min_version(p_version text)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_version text := coalesce(trim(p_version), '');
begin
  if not public.is_app_admin(auth.uid()) then
    raise exception 'not an app admin';
  end if;
  if v_version <> '' and v_version !~ '^v?[0-9]+(\.[0-9]+)*$' then
    raise exception 'invalid version format';
  end if;
  update public.site_config
     set min_version = v_version,
         updated_at = now()
   where id = 1;
end;
$$;

revoke execute on function public.admin_overview() from public, anon;
revoke execute on function public.admin_list_users(int) from public, anon;
revoke execute on function public.admin_set_user_deactivated(uuid, boolean) from public, anon;
revoke execute on function public.admin_set_announcement(text) from public, anon;
revoke execute on function public.admin_set_registration(boolean, boolean) from public, anon;
revoke execute on function public.admin_set_feature_flags(boolean, boolean, boolean) from public, anon;
revoke execute on function public.admin_set_maintenance(boolean, text) from public, anon;
revoke execute on function public.admin_set_min_version(text) from public, anon;
grant execute on function public.admin_overview() to authenticated;
grant execute on function public.admin_list_users(int) to authenticated;
grant execute on function public.admin_set_user_deactivated(uuid, boolean) to authenticated;
grant execute on function public.admin_set_announcement(text) to authenticated;
grant execute on function public.admin_set_registration(boolean, boolean) to authenticated;
grant execute on function public.admin_set_feature_flags(boolean, boolean, boolean) to authenticated;
grant execute on function public.admin_set_maintenance(boolean, text) to authenticated;
grant execute on function public.admin_set_min_version(text) to authenticated;

-- ---------- 4. 註冊守衛觸發器（伺服器側真攔） ----------

-- 註冊關閉：profiles 建行前直接拒（Auth 帳號已建也沒用，
-- App 的半成品註冊恢復路徑會接住：重開註冊後登入即可續完）。
create or replace function public.guard_registration_closed()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_open boolean;
begin
  select registration_open into v_open
    from public.site_config where id = 1;
  if v_open is not null and not v_open then
    raise exception 'registration closed';
  end if;
  return new;
end;
$$;

drop trigger if exists profiles_registration_closed on public.profiles;
create trigger profiles_registration_closed
  before insert on public.profiles
  for each row execute function public.guard_registration_closed();

-- 開放註冊（邀請碼制關）：新行建好後自動激活。走 UPDATE，
-- 不受 INSERT 政策 activated=false 的 WITH CHECK 管轄；
-- 不碰 tchat_id，不觸發 v7 的 tchat 守衛。
create or replace function public.auto_activate_open_registration()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_invite boolean;
begin
  select invite_required into v_invite
    from public.site_config where id = 1;
  if v_invite is not null and not v_invite and not new.activated then
    update public.profiles set activated = true where id = new.id;
  end if;
  return null;
end;
$$;

drop trigger if exists profiles_auto_activate on public.profiles;
create trigger profiles_auto_activate
  after insert on public.profiles
  for each row execute function public.auto_activate_open_registration();

-- ---------- 驗證查詢（跑完對一眼） ----------
-- (a) 配置行在位：應回 1 行，欄位齊、值為默認。
-- select * from public.site_config;
-- (b) 停用欄在位：應回 1 行 boolean。
-- select column_name, data_type from information_schema.columns
--  where table_schema = 'public' and table_name = 'profiles'
--    and column_name = 'deactivated';
-- (c) 站長函數在位：應回 8 行（admin_overview 起）。
-- select proname from pg_proc
--  where pronamespace = 'public'::regnamespace
--    and proname like 'admin\_%' escape '\'
--  order by proname;
-- (d) 註冊守衛觸發器在位：應回 2 行。
-- select tgname from pg_trigger
--  where tgrelid = 'public.profiles'::regclass
--    and tgname in ('profiles_registration_closed', 'profiles_auto_activate');
