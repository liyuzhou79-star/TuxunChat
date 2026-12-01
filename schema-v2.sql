-- ============================================================
-- 聊天 App 后端结构 v2 追加（朋友圈 + 密钥恢复）（Supabase / Postgres）
-- 用法：先跑完 schema.sql，再在 SQL Editor 里整段粘贴本文件，点 Run。
-- 可重复运行：重复跑不会报错，也不会动已有数据。
-- 内容：profiles 加 key_backup 栏；新建 moments / moment_likes /
--       moment_comments 三张表 + 全部 RLS 规则 + 实时推送登记
--       + 私有存储桶 moments。
-- 设计口径：朋友圈是「好友可见」内容，正文存明文，靠行级权限
--       保证只有作者本人和已接受的好友能看；这和私聊的端到端
--       加密是两套口径，App 发表页会向用户如实说明。
-- ============================================================

-- ---------- 1. profiles 加栏：恢复密码加密过的私钥备份 ----------
alter table public.profiles
  add column if not exists key_backup text;
-- 备份 blob 本身已被恢复密码加密（AES-256-GCM），服务器存的只是密文。
-- 读写都走 profiles 原有的行级规则（只能读全部资料行、只能改自己行），
-- 不需要为这一栏单开策略。

-- ---------- 2. 朋友圈动态 ----------
create table if not exists public.moments (
  id          uuid primary key default gen_random_uuid(),
  author_id   uuid not null references public.profiles (id) on delete cascade,
  body        text not null default '',
  image_paths text[] not null default '{}',  -- moments 桶内路径：<作者uid>/<文件名>
  created_at  timestamptz not null default now()
);

create index if not exists moments_feed_idx
  on public.moments (created_at desc);
create index if not exists moments_author_idx
  on public.moments (author_id, created_at desc);

alter table public.moments enable row level security;

-- 可见性：作者本人，或与作者是已接受好友的人。
drop policy if exists "moments_read" on public.moments;
create policy "moments_read" on public.moments
  for select to authenticated
  using (
    author_id = auth.uid()
    or exists (
      select 1 from public.friendships f
      where f.status = 'accepted'
        and ((f.requester_id = auth.uid() and f.addressee_id = author_id)
          or (f.addressee_id = auth.uid() and f.requester_id = author_id))
    )
  );
-- 只能以自己名义发表
drop policy if exists "moments_insert" on public.moments;
create policy "moments_insert" on public.moments
  for insert to authenticated
  with check (author_id = auth.uid());
-- 只能删自己的动态（点赞/评论行靠外键级联一起清）
drop policy if exists "moments_delete" on public.moments;
create policy "moments_delete" on public.moments
  for delete to authenticated
  using (author_id = auth.uid());

-- ---------- 3. 点赞 ----------
create table if not exists public.moment_likes (
  moment_id  uuid not null references public.moments (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (moment_id, user_id)
);

alter table public.moment_likes enable row level security;

-- 能看见这条动态的人才能看见它的点赞
drop policy if exists "moment_likes_read" on public.moment_likes;
create policy "moment_likes_read" on public.moment_likes
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or exists (
            select 1 from public.friendships f
            where f.status = 'accepted'
              and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
          ))
    )
  );
-- 只能给自己点赞，且动态得是自己看得见的
drop policy if exists "moment_likes_insert" on public.moment_likes;
create policy "moment_likes_insert" on public.moment_likes
  for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or exists (
            select 1 from public.friendships f
            where f.status = 'accepted'
              and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
          ))
    )
  );
-- 取消赞只能取消自己的
drop policy if exists "moment_likes_delete" on public.moment_likes;
create policy "moment_likes_delete" on public.moment_likes
  for delete to authenticated
  using (user_id = auth.uid());

-- ---------- 4. 评论 ----------
create table if not exists public.moment_comments (
  id         uuid primary key default gen_random_uuid(),
  moment_id  uuid not null references public.moments (id) on delete cascade,
  author_id  uuid not null references public.profiles (id) on delete cascade,
  body       text not null,
  created_at timestamptz not null default now()
);

create index if not exists moment_comments_moment_idx
  on public.moment_comments (moment_id, created_at);

alter table public.moment_comments enable row level security;

-- 能看见这条动态的人才能看见它的评论
drop policy if exists "moment_comments_read" on public.moment_comments;
create policy "moment_comments_read" on public.moment_comments
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or exists (
            select 1 from public.friendships f
            where f.status = 'accepted'
              and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
          ))
    )
  );
-- 只能以自己名义评论，且动态得是自己看得见的
drop policy if exists "moment_comments_insert" on public.moment_comments;
create policy "moment_comments_insert" on public.moment_comments
  for insert to authenticated
  with check (
    author_id = auth.uid()
    and exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or exists (
            select 1 from public.friendships f
            where f.status = 'accepted'
              and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
          ))
    )
  );
-- 评论只能删自己的
drop policy if exists "moment_comments_delete" on public.moment_comments;
create policy "moment_comments_delete" on public.moment_comments
  for delete to authenticated
  using (author_id = auth.uid());

-- 实时推送：新动态/新赞/新评论即时推给在线的人
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'moments'
  ) then
    alter publication supabase_realtime add table public.moments;
  end if;
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'moment_likes'
  ) then
    alter publication supabase_realtime add table public.moment_likes;
  end if;
  if not exists (
    select 1 from pg_publication_tables
     where pubname = 'supabase_realtime'
       and schemaname = 'public'
       and tablename = 'moment_comments'
  ) then
    alter publication supabase_realtime add table public.moment_comments;
  end if;
end $$;

-- ---------- 5. 朋友圈图片存储桶（私有） ----------
-- 路径约定：<作者uid>/<文件名>。图不加密，靠桶策略控可见性：
-- 本人或作者的已接受好友能下，上传/删除只能动自己文件夹。
insert into storage.buckets (id, name, public)
values ('moments', 'moments', false)
on conflict (id) do nothing;

drop policy if exists "moments_images_insert" on storage.objects;
create policy "moments_images_insert" on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'moments'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "moments_images_read" on storage.objects;
create policy "moments_images_read" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'moments'
    and (
      (storage.foldername(name))[1] = auth.uid()::text
      or exists (
        select 1 from public.friendships f
        where f.status = 'accepted'
          and ((f.requester_id = auth.uid()
                and f.addressee_id::text = (storage.foldername(name))[1])
            or (f.addressee_id = auth.uid()
                and f.requester_id::text = (storage.foldername(name))[1]))
      )
    )
  );

drop policy if exists "moments_images_delete" on storage.objects;
create policy "moments_images_delete" on storage.objects
  for delete to authenticated
  using (
    bucket_id = 'moments'
    and (storage.foldername(name))[1] = auth.uid()::text
  );
