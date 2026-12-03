-- ============================================================
-- schema-v26.sql — FCM 系统推送的 token 表（v2.3.56 §119）
-- 一张表：push_tokens。客户端拿到 Firebase token 后写一行
-- （user_id＋token＋platform＋updated_at），服务器端发推送
-- 时按 user_id 查 token。服务器发送端（服务账号密钥＋发送
-- 逻辑）是下一步，不在本文件里。
--
-- 注意：v26 原先排给钱包大版——钱包的三份顺延为
-- v27／v28／v29（见 DESIGN.md §119.7）。
-- ============================================================

create table if not exists public.push_tokens (
  user_id uuid primary key references auth.users(id) on delete cascade,
  token text not null,
  platform text not null default 'android',
  updated_at timestamptz not null default now()
);

alter table public.push_tokens enable row level security;

-- 只有本人能读写自己的 token 行。
drop policy if exists push_tokens_owner_all on public.push_tokens;
create policy push_tokens_owner_all on public.push_tokens
  for all to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

revoke all on table public.push_tokens from public;
grant select, insert, update, delete on table public.push_tokens
  to authenticated;

-- ---------- 跑后核查 ----------
-- 1) 表应在位
select to_regclass('public.push_tokens') as push_tokens_table;
-- 2) authenticated 应有读写权（应为 t；anon 应全为 f）
select has_table_privilege('authenticated', 'public.push_tokens',
         'select, insert, update, delete') as authenticated_rw;
select has_table_privilege('anon', 'public.push_tokens', 'select')
  as anon_select;
-- 3) RLS 应开启（relrowsecurity 应为 t）
select relname, relrowsecurity
  from pg_class where relname = 'push_tokens';
-- 4) 策略应在位
select policyname, cmd
  from pg_policies where tablename = 'push_tokens';
