-- TuxunChat schema-v4：表级授权补丁（可重复运行）
-- 背景：建项目时按长期口径没有勾「自动授予新表 API 权限」，
-- 而 schema.sql / v2 / v3 只写了 RLS 策略、漏了表级 GRANT，
-- 导致 API 拿着合法钥匙也会报 42501 permission denied。
-- 本文件只补授权：行级可见范围仍由各表 RLS 策略说了算。
-- 匿名角色 anon 不给任何表权限；登录用户 authenticated 按下表给。

grant select, insert, update, delete on public.profiles        to authenticated;
grant select, insert, update, delete on public.friendships     to authenticated;
grant select, insert, update, delete on public.messages        to authenticated;
grant select, insert, update, delete on public.moments         to authenticated;
grant select, insert, update, delete on public.moment_likes    to authenticated;
grant select, insert, update, delete on public.moment_comments to authenticated;
grant select, insert, update, delete on public.groups          to authenticated;
grant select, insert, update, delete on public.group_members   to authenticated;
grant select, insert, update, delete on public.group_keys      to authenticated;
grant select, insert, update, delete on public.group_messages  to authenticated;

-- 邀请码表不给任何直接读写：只能通过核销函数使用，防枚举。
revoke all on public.invite_codes from anon, authenticated;
grant execute on function public.redeem_invite_code(text) to authenticated;
