-- ============================================================
-- TuxunChat 授權補丁 2（grants fix 2，v2.3.11 寫入面巡查產出）
--
-- 背景：v2.3.11 把 App 的全部後台寫入面逐個對賬了一遍。表與
-- 列級權限在 schema-v15-grants-fix 之後已全對齊，只剩兩處
-- 不在表/列層的缺口：
--
--   1. 函數 set_group_burn（v15 §4）：同文件其他函數全做了
--      「revoke execute from public, anon + grant execute to
--      authenticated」，獨它漏了——現靠 Postgres 函數默認的
--      PUBLIC 可執行在跑。函數內有 auth.uid() 與群成員檢查，
--      所以沒出事，但 anon 也能試調，口徑與全文件不一致。
--   2. storage 的 chat-images 桶沒有 UPDATE 策略：App 的附件
--      補傳路徑（ensureAttachmentUploaded）用 upsert=true；
--      當「文件不存在」的判斷因瞬時故障誤判、文件其實在時，
--      upsert 走 UPDATE 分支必被拒，補傳失敗（消息保持發送
--      失敗態，不假裝成功，但治不好）。
--
-- 本文件只補授權與策略，不動表結構、不動既有策略；可重複
-- 執行。執行後請跑文件尾的驗證查詢。
-- ============================================================

-- ---------- 1. set_group_burn 與 v15 其餘函數對齊 ----------
revoke execute on function public.set_group_burn(uuid, int) from public, anon;
grant execute on function public.set_group_burn(uuid, int) to authenticated;

-- ---------- 2. chat-images 補 UPDATE 策略 ----------
-- 口徑與 chat_images_insert / chat_images_delete 一致：只許
-- 覆蓋自己文件夾（路徑第一段 = 本人 uid）下的文件。upsert 的
-- UPDATE 分支同時需要 USING（舊行可見）與 WITH CHECK（新行
-- 合規），兩邊都收在自己文件夾。
drop policy if exists "chat_images_update" on storage.objects;
create policy "chat_images_update" on storage.objects
  for update to authenticated
  using (
    bucket_id = 'chat-images'
    and (storage.foldername(name))[1] = auth.uid()::text
  )
  with check (
    bucket_id = 'chat-images'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

-- ---------- 驗證（執行後跑） ----------
-- ① set_group_burn：authenticated 應為 true、anon 應為 false
-- select has_function_privilege('authenticated',
--          'public.set_group_burn(uuid, integer)', 'EXECUTE') as burn_auth_ok,
--        has_function_privilege('anon',
--          'public.set_group_burn(uuid, integer)', 'EXECUTE') as burn_anon_blocked;
-- ② chat_images_update 策略應在位（一行）
-- select policyname, cmd from pg_policies
--  where schemaname = 'storage' and tablename = 'objects'
--    and policyname = 'chat_images_update';
