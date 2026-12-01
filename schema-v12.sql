-- TuxunChat schema v12：导出与销毁的服务器删除政策（v2.2.0，设计卡 §31.5）
--
-- 本文件幂等、可重复运行，只在 v11 之上增量，不动 v1–v11 已跑内容：
-- messages 表现有政策只有 select / insert / update——没有 DELETE
-- 政策，客户端删不掉任何一行。「导出与销毁」到期要删的服务器
-- 数据里，消息行只删自己发出的：本文件只加这一条政策，用
-- sender_id = auth.uid() 卡死——别人发的行（包括发给我的）谁也
-- 删不掉，存储侧的删除政策 chat_images_delete 在 schema.sql 里
-- 已有（只能删自己文件夹下的文件），本文件不碰。
--
-- 跑法：Supabase 后台 → SQL Editor → 整份粘贴运行，见 Success
-- 即成。跑完用文件末尾的验证查询核对。
-- 注意：本文件没跑之前，App 全部照常：导出、倒计时、本地销毁
-- 都能用，只是服务器行删除会失败并如实计入销毁回执（回执里会
-- 写有几条没删掉），绝不假装删掉。

-- ---------- 1. 我发出的消息行可删 ----------
drop policy if exists "messages_delete_own" on public.messages;
create policy "messages_delete_own" on public.messages
  for delete to authenticated
  using (sender_id = auth.uid());

-- ---------- 验证查询（跑完对一眼） ----------
-- 应回 1 行：policyname = messages_delete_own，cmd = DELETE。
-- select policyname, cmd from pg_policies
--  where schemaname = 'public' and tablename = 'messages'
--    and policyname = 'messages_delete_own';
