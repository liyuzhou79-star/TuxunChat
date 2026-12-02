-- ============================================================
-- TuxunChat schema-v15 授權補丁（grants fix）
--
-- 背景：schema-v15 建了新表/新列、寫全了 RLS 策略，卻沒有給
-- authenticated 角色任何 GRANT。本項目的權限模型是顯式授權
-- （v4 起逐表授權；v5 把 profiles 的 UPDATE 收成列級授權），
-- 於是 v15 的新面全部回 42501 permission denied：
--   - statuses / status_likes / status_comments（狀態整鏈）
--   - temp_convs（臨時會話建房/改房）
--   - conv_burn（焚毀定時讀寫）、conv_wipes（雙刪讀取）
--   - shared_videos（短視頻列表/投稿/刪自己的）
--   - profiles 新列 gender / region / moments_range /
--     media_over_since（不在 v5 起的列級 UPDATE 名單里）
-- 本文件只補 GRANT，不動表結構、不動 RLS 策略；可重複執行。
-- ============================================================

-- profiles：v15 四個新列補列級 UPDATE（SELECT 是表級、在位）
grant update (gender, region, moments_range, media_over_since)
  on public.profiles to authenticated;

-- 狀態三表（與 v15 已在位的 RLS 策略逐項對齊）
grant select, insert, update, delete on public.statuses to authenticated;
grant select, insert, delete on public.status_likes to authenticated;
grant select, insert, delete on public.status_comments to authenticated;

-- 臨時會話（策略只有 read/insert/update，不授 delete）
grant select, insert, update on public.temp_convs to authenticated;

-- 焚毀定時（upsert 需要 insert + update；讀取需要 select）
grant select, insert, update on public.conv_burn to authenticated;

-- 雙向刪除記錄（App 只讀；寫入走既有安全定義函數）
grant select on public.conv_wipes to authenticated;

-- 短視頻（讀/投稿/刪自己的）
grant select, insert, delete on public.shared_videos to authenticated;

-- ---------- 驗證（執行後跑，應全部回 has_* = true） ----------
-- select has_table_privilege('authenticated','public.statuses','INSERT') as statuses_ins,
--        has_table_privilege('authenticated','public.shared_videos','SELECT') as videos_sel,
--        has_table_privilege('authenticated','public.temp_convs','INSERT') as temp_ins,
--        has_table_privilege('authenticated','public.conv_burn','UPDATE') as burn_upd,
--        has_table_privilege('authenticated','public.conv_wipes','SELECT') as wipes_sel,
--        has_column_privilege('authenticated','public.profiles','gender','UPDATE') as gender_upd,
--        has_column_privilege('authenticated','public.profiles','region','UPDATE') as region_upd,
--        has_column_privilege('authenticated','public.profiles','moments_range','UPDATE') as range_upd,
--        has_column_privilege('authenticated','public.profiles','media_over_since','UPDATE') as media_upd;
