-- TuxunChat schema v14：S15 兌碼限流收尾＋好友朋友圈權限下沉 RLS
-- （v2.2.3，設計卡 §34）
--
-- 本文件冪等、可重複運行，只在 v1–v13 之上增量，不動已跑內容：
-- §1 S15：新表 invite_redeem_attempts（兌碼失敗計數，只許
--     security definer 的 redeem 函數碰）＋redeem_invite_code
--     加窗口限流：同帳號 15 分鐘窗口內失敗滿 5 次 → 鎖 15
--     分鐘，鎖定期 raise 'redeem rate limited'（App 靠此標記
--     串辨認限流、給人話提示）。已激活短路（v13）不計嘗試；
--     成功即清該帳號計數。
-- §2 朋友圈權限強攔：新輔助函數 moments_pair_blocked（與客戶
--     端 FriendPermissions 的 authorBlocksViewer ||
--     viewerHidesAuthor 逐字等價），把「不讓他看／不看他的」
--     條件下沉進 moments_read、moment_likes_read、
--     moment_comments_read、moment_likes_insert、
--     moment_comments_insert 五條政策與桶的
--     moments_images_read 好友分支。各政策其餘結構逐字保留
--     v6/v2 現行版：特別是 likes/comments 四政策本就沒有
--     remind 分支（S13 產品口徑未定），本版原樣不碰；
--     visibility 軸（private 動態的圖）屬 S8 未拍板項，桶政策
--     本版只動 block/hide 軸。
--
-- 跑法：Supabase 後台 → SQL Editor → 整份粘貼運行，見 Success
-- 即成。跑完用文件末尾的驗證查詢核對。
-- 注意：本文件沒跑之前，App 全部照常（fail-soft）：兌碼無限
-- 流（維持 v13 口徑）、朋友圈權限維持客戶端裝配層過濾
-- （v2.1.5 口徑，App 內行為不變），跑通後兩層自動疊加生效，
-- 不用再發版。

-- ---------- §1 S15：兌碼嘗試表＋限流版 redeem ----------

create table if not exists public.invite_redeem_attempts (
  user_id         uuid primary key references public.profiles (id) on delete cascade,
  failures        int not null default 0,
  window_started_at timestamptz not null default now(),
  locked_until    timestamptz
);

alter table public.invite_redeem_attempts enable row level security;
-- 不建任何政策、不授任何權限：只有 redeem 函數（security
-- definer）能讀寫這張表，API 直查直改無門。
revoke all on public.invite_redeem_attempts from anon, authenticated;

-- 與 v13 §9 同結構，加限流三段（見文件頭 §1）。
create or replace function public.redeem_invite_code(p_code text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_used_by uuid;
  v_failures int;
  v_window timestamptz;
  v_locked timestamptz;
begin
  -- v13：已激活的帳號直接回 false，且不給任何碼打戳、不計嘗試。
  if exists (
    select 1 from public.profiles
     where id = auth.uid() and activated
  ) then
    return false;
  end if;

  -- v14：鎖定期內直接拒絕。標記串 'redeem rate limited' 是
  -- App 辨認限流的唯一判據，不許改字。
  select failures, window_started_at, locked_until
    into v_failures, v_window, v_locked
    from public.invite_redeem_attempts
   where user_id = auth.uid();
  if v_locked is not null and v_locked > now() then
    raise exception 'redeem rate limited';
  end if;

  select used_by into v_used_by
    from public.invite_codes
   where code = p_code
   for update;
  if not found or v_used_by is not null then
    -- 失敗記一次：窗口 15 分鐘，窗口內滿 5 次鎖 15 分鐘
    -- （鎖時計數歸零，冷卻結束從零開始，不背舊賬）。
    if v_failures is null
       or v_window < now() - interval '15 minutes' then
      insert into public.invite_redeem_attempts
        (user_id, failures, window_started_at, locked_until)
      values (auth.uid(), 1, now(), null)
      on conflict (user_id) do update
        set failures = 1,
            window_started_at = now(),
            locked_until = null;
    elsif v_failures + 1 >= 5 then
      update public.invite_redeem_attempts
         set failures = 0,
             window_started_at = now(),
             locked_until = now() + interval '15 minutes'
       where user_id = auth.uid();
    else
      update public.invite_redeem_attempts
         set failures = v_failures + 1
       where user_id = auth.uid();
    end if;
    return false;
  end if;

  -- 成功：先清該帳號的嘗試記錄，再走原激活流程。
  delete from public.invite_redeem_attempts
   where user_id = auth.uid();
  update public.invite_codes
     set used_by = auth.uid(), used_at = now()
   where code = p_code;
  update public.profiles
     set activated = true
   where id = auth.uid();
  return true;
end;
$$;

revoke execute on function public.redeem_invite_code(text) from public, anon;
grant execute on function public.redeem_invite_code(text) to authenticated;

-- ---------- §2 朋友圈權限下沉：pair 攔截判定 ----------

-- 與客戶端 FriendPermissions 逐字等價：兩人之間那一行
-- friendships 上，作者角色的 block 欄（不讓對方看我的）或
-- 觀看者角色的 hide 欄（不看他的）任一為真即攔。自己對自己
-- 無好友行，恒回 false（作者看自己永遠放行）。
create or replace function public.moments_pair_blocked(
  p_viewer uuid,
  p_author uuid
)
returns boolean
language sql
security definer
set search_path = public
stable
as $$
  select exists (
    select 1 from public.friendships f
     where (f.requester_id = p_author and f.addressee_id = p_viewer
            and f.moments_block_by_requester)
        or (f.addressee_id = p_author and f.requester_id = p_viewer
            and f.moments_block_by_addressee)
        or (f.requester_id = p_viewer and f.addressee_id = p_author
            and f.moments_hide_by_requester)
        or (f.addressee_id = p_viewer and f.requester_id = p_author
            and f.moments_hide_by_addressee)
  );
$$;

revoke execute on function public.moments_pair_blocked(uuid, uuid) from public, anon;
grant execute on function public.moments_pair_blocked(uuid, uuid) to authenticated;

-- moments_read：v6 §9 版結構不動，作者分支外整體加
-- not moments_pair_blocked（remind 與 public+好友兩分支同攔，
-- 對齊 App §29.4「提醒不過權限門」口徑）。
drop policy if exists "moments_read" on public.moments;
create policy "moments_read" on public.moments
  for select to authenticated
  using (
    author_id = auth.uid()
    or (
      not public.moments_pair_blocked(auth.uid(), author_id)
      and (
        auth.uid() = any(remind_user_ids)
        or (
          visibility = 'public'
          and exists (
            select 1 from public.friendships f
            where f.status = 'accepted'
              and ((f.requester_id = auth.uid() and f.addressee_id = author_id)
                or (f.addressee_id = auth.uid() and f.requester_id = author_id))
          )
        )
      )
    )
  );

-- moment_likes_read：v6 §3 版父動態門加 not blocked。
drop policy if exists "moment_likes_read" on public.moment_likes;
create policy "moment_likes_read" on public.moment_likes
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

-- moment_comments_read：同上。
drop policy if exists "moment_comments_read" on public.moment_comments;
create policy "moment_comments_read" on public.moment_comments
  for select to authenticated
  using (
    exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

-- moment_likes_insert：v6 §3 版結構加 not blocked（寫側強攔：
-- 被攔者用任何客戶端都點不了讚）。
drop policy if exists "moment_likes_insert" on public.moment_likes;
create policy "moment_likes_insert" on public.moment_likes
  for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

-- moment_comments_insert：同上。
drop policy if exists "moment_comments_insert" on public.moment_comments;
create policy "moment_comments_insert" on public.moment_comments
  for insert to authenticated
  with check (
    author_id = auth.uid()
    and exists (
      select 1 from public.moments m
      where m.id = moment_id
        and (m.author_id = auth.uid()
          or (
            not public.moments_pair_blocked(auth.uid(), m.author_id)
            and m.visibility = 'public'
            and exists (
              select 1 from public.friendships f
              where f.status = 'accepted'
                and ((f.requester_id = auth.uid() and f.addressee_id = m.author_id)
                  or (f.addressee_id = auth.uid() and f.requester_id = m.author_id))
            )
          ))
    )
  );

-- 桶 moments_images_read：v2 版好友分支加 not blocked（只動
-- block/hide 軸；visibility 軸屬 S8 未拍板項，不碰）。路徑第
-- 一段恒為上傳者 uid（insert 政策卡死自己文件夾），轉 uuid
-- 安全。
drop policy if exists "moments_images_read" on storage.objects;
create policy "moments_images_read" on storage.objects
  for select to authenticated
  using (
    bucket_id = 'moments'
    and (
      (storage.foldername(name))[1] = auth.uid()::text
      or (
        exists (
          select 1 from public.friendships f
          where f.status = 'accepted'
            and ((f.requester_id = auth.uid()
                  and f.addressee_id::text = (storage.foldername(name))[1])
              or (f.addressee_id = auth.uid()
                  and f.requester_id::text = (storage.foldername(name))[1]))
        )
        and not public.moments_pair_blocked(
          auth.uid(),
          ((storage.foldername(name))[1])::uuid
        )
      )
    )
  );

-- ---------- 驗證查詢（跑完對一眼） ----------
-- 1) 嘗試表在位：應回 1 行 invite_redeem_attempts。
-- select table_name from information_schema.tables
--  where table_schema = 'public'
--    and table_name = 'invite_redeem_attempts';
-- 2) 六條政策在位：應回 6 行。
-- select policyname from pg_policies
--  where schemaname in ('public', 'storage')
--    and policyname in ('moments_read', 'moment_likes_read',
--                       'moment_comments_read', 'moment_likes_insert',
--                       'moment_comments_insert', 'moments_images_read')
--  order by policyname;
-- 3) 函數在位：應回 2 行（moments_pair_blocked、redeem_invite_code）。
-- select proname from pg_proc
--  where pronamespace = 'public'::regnamespace
--    and proname in ('moments_pair_blocked', 'redeem_invite_code')
--  order by proname;
