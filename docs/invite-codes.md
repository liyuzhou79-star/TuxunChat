# 邀请码怎么管（站长手册）

TuxunChat 是邀请码注册：一个人注册要用掉一个邀请码，没码就注册不了。
邀请码都存在数据库的 `invite_codes` 表里，只能在 Supabase 后台的
SQL Editor 里管（App 里没有管理入口，这是故意的——码不经过任何人的手机）。

下面所有 SQL 都是在 Supabase 后台 → SQL Editor 里粘贴 → 点 Run。
一条一条来，别一次全粘。

**先做这一件**：先把仓库根目录的 `schema-v4-grants.sql` 在 SQL Editor
里跑一遍，再回来生成邀请码。那份文件是补表级授权的——不跑的话，
App 那边拿着钥匙调接口也会报 42501 没权限，邀请码核销也用不了。
跑过一次就行，重复跑也没事。

## 一、批量生成邀请码

一次生成 10 个，把最后的数字改成你要的个数；`note` 是备注，
写这批码是给谁的，以后好认：

```sql
insert into public.invite_codes (code, note)
select 'TC-' || upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 8)),
       '给小明'
from generate_series(1, 10);
```

生成完看一眼这批码都是啥（复制下来发给对应的人）：

```sql
select code, note, created_at
from public.invite_codes
where used_by is null
order by created_at desc
limit 10;
```

## 二、看还剩几个、用了几个

```sql
select
  count(*) filter (where used_by is null)     as 还剩几个,
  count(*) filter (where used_by is not null) as 已经用了几个
from public.invite_codes;
```

看每个用掉的码是谁用的：

```sql
select i.code, i.note, p.username as 使用者, i.used_at as 使用时间
from public.invite_codes i
join public.profiles p on p.id = i.used_by
where i.used_by is not null
order by i.used_at desc;
```

## 三、作废没用掉的码

作废 = 直接删掉没被用过的码。删掉之后，拿这个码注册会被拒绝。

全部未用码一次作废（比如码泄露了，要整批换掉）：

```sql
delete from public.invite_codes where used_by is null;
```

只作废某一备注的一批：

```sql
delete from public.invite_codes
where used_by is null and note = '给小明';
```

只作废某一个码（把码换成你要作废的那个）：

```sql
delete from public.invite_codes
where code = 'TC-XXXXXXXX' and used_by is null;
```

注意：上面每条都带了 `used_by is null`，意思是只删没用过的。
已经用掉的码别删——那是「谁邀请进来的」记录，留着有用。

## 四、安全提醒

- 一个码只发给一个人。发出去之前在 `note` 里写清给谁，
  将来出问题能对上号。
- 别把一整批码发到公开的地方（群里、帖子里）。码就是门钥匙，
  谁捡到谁就能注册。
- 怀疑码泄露了：先按第三节整批作废未用码，再重新生成一批。
- 生成码不需要填 `created_by`，留空没关系。
