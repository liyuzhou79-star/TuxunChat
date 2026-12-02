# 後台權限核對清單（Backend Permissions Checklist）

本文件是 App 全部後台寫入面的權限真源：每張表/每個函數/每個存儲桶，
App 需要什麼權限、授權在哪個 schema 文件里、怎麼驗證。

**鐵規矩（v15 漏 GRANT 的教訓，2026-12-02）**：任何 schema 變更必須
同批帶上 GRANT，並在合併前跑本文件尾部的驗證 SQL——只驗「表/列在位」
不算驗證，必須驗「角色有權」（has_*_privilege）。App 側的對應口徑：
42501 一律報「伺服器還差一步設置」，不許翻成「還沒開通」類假話
（App 分類尺在 `data/WriteErrorLogic.kt`）。

權限模型：顯式授權。v4 起逐表授權；v5 把 profiles 的 UPDATE 收成
列級授權；函數口徑是「revoke execute from public, anon + grant
execute to authenticated」（安全定義函數亦然——定義者身份繞的是
行級策略與表權限，不是呼叫方的 EXECUTE 權限）。

## 1. 表（authenticated 角色）

| 表 | App 操作 | 授權來源 |
|---|---|---|
| profiles | SELECT（表級）、INSERT（註冊建行）、UPDATE 僅限列（見 §2） | v4（S/I）、v5 起 UPDATE 改列級 |
| profile_secrets | SELECT / INSERT / UPDATE（upsert）/ DELETE | schema-v5 |
| friendships | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants |
| messages | SELECT / INSERT / UPDATE / DELETE（刪除僅限自己發出的行，策略在 v12） | schema-v4-grants |
| group_messages | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants（UPDATE 在 v6 重申） |
| groups | SELECT / INSERT / UPDATE / DELETE（burn 兩列只走 set_group_burn） | schema-v4-grants |
| group_members | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants |
| group_keys | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants |
| moments | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants |
| moment_likes | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants |
| moment_comments | SELECT / INSERT / UPDATE / DELETE | schema-v4-grants |
| statuses | SELECT / INSERT / UPDATE / DELETE | schema-v15-grants-fix |
| status_likes | SELECT / INSERT / DELETE | schema-v15-grants-fix |
| status_comments | SELECT / INSERT / DELETE | schema-v15-grants-fix |
| temp_convs | SELECT / INSERT / UPDATE（不授 DELETE：到期由伺服器清理） | schema-v15-grants-fix |
| conv_burn | SELECT / INSERT / UPDATE（upsert 需 INSERT+UPDATE） | schema-v15-grants-fix |
| conv_wipes | SELECT only（寫入只走 wipe_conversation 安全定義函數；v15 已 revoke I/U/D） | schema-v15-grants-fix |
| shared_videos | SELECT / INSERT / DELETE | schema-v15-grants-fix |
| site_config | SELECT only（寫入只走 admin_set_* 安全定義函數） | schema-v11 |
| invite_codes | **無直接權限**（v4 revoke all；只走管理/核銷 RPC） | — |
| invite_redeem_attempts | **無權限**（v14 revoke all；只有核銷函數內部用） | — |

## 2. profiles 列級 UPDATE（v5 revoke 整表後逐列授）

| 列 | 授權來源 |
|---|---|
| display_name、avatar_path、public_key | schema-v5-policies |
| bio | schema-v8-bio |
| tchat_id | schema-v6-policies |
| pat_suffix | schema-v10 |
| gender、region、moments_range、media_over_since | schema-v15-grants-fix |

不在名單的列（username、activated、deactivated、id 等）App 不許直寫：
activated 由核銷函數以定義者身份改，deactivated 由 admin 函數改。

## 3. 函數 EXECUTE（App 直接呼叫的 RPC）

| 函數 | 授權來源 |
|---|---|
| redeem_invite_code(text) | v4 授 authenticated；v13/v14 revoke public, anon 後重申 |
| resolve_login_id(text) | schema-v9（anon + authenticated，登入前要用） |
| admin_am_i()、admin_create_invite_codes(int, text)、admin_list_invite_codes()、admin_revoke_invite_code(text)、admin_storage_usage() | schema-v6-policies（revoke public, anon） |
| admin_overview()、admin_list_users(int)、admin_set_user_deactivated(uuid, boolean)、admin_set_announcement(text)、admin_set_registration(boolean, boolean)、admin_set_feature_flags(boolean, boolean, boolean)、admin_set_maintenance(boolean, text)、admin_set_min_version(text) | schema-v11（grant authenticated + revoke public, anon） |
| delete_my_account() | schema-v6-policies |
| group_set_announcement(uuid, text)、group_set_member_role(uuid, uuid, text)、group_set_member_mute(uuid, uuid, timestamptz)、group_set_all_muted(uuid, boolean)、group_transfer_ownership(uuid, uuid) | schema-v6-policies（v13 只 revoke public, anon，authenticated 授權在位） |
| wipe_conversation(uuid)、burn_expire_message(uuid)、burn_expire_group_message(uuid) | schema-v15（grant authenticated + revoke public, anon） |
| set_group_burn(uuid, int) | ⚠️ **schema-grants-fix-2**（v15 漏授，此前靠函數默認 PUBLIC 可執行） |

策略內部函數（App 不直接呼叫，但策略依賴、同樣要有 EXECUTE）：
is_group_member、is_app_admin、group_member_role、group_can_post（v13）、
moments_pair_blocked（v14）、moments_range_cutoff、status_visible_to（v15）。

伺服器專用、App 永不呼叫：cleanup_old_media / cleanup_status_images /
cleanup_temp_convs / cleanup_burned（v15 已 revoke 到只剩定時任務）。

## 4. Storage 桶策略（storage.objects）

| 桶 | INSERT | SELECT | UPDATE | DELETE | 來源 |
|---|---|---|---|---|---|
| chat-images | ✓ 自己文件夾 | ✓ 路徑雙方 | ⚠️ **schema-grants-fix-2 補**（App 補傳走 upsert） | ✓ 自己文件夾 | schema.sql / v3 |
| moments | ✓ 自己文件夾 | ✓ 自己+好友（v14 加 pair-blocked 條件） | ✗ 設計如此（新文件名+先刪後傳，App 不 upsert 此桶） | ✓ 自己文件夾 | schema-v2 / v14 |
| backups | ✓ 自己文件夾 | ✓ 自己文件夾 | ✓ 自己文件夾 | ✓ 自己文件夾 | schema-v6-policies |

## 5. 驗證 SQL（任何 schema 變更後整段跑，應全 true）

```sql
select
  -- 表級
  has_table_privilege('authenticated','public.friendships','INSERT') as friendships_ins,
  has_table_privilege('authenticated','public.messages','UPDATE') as messages_upd,
  has_table_privilege('authenticated','public.group_messages','INSERT') as group_messages_ins,
  has_table_privilege('authenticated','public.groups','UPDATE') as groups_upd,
  has_table_privilege('authenticated','public.group_members','DELETE') as group_members_del,
  has_table_privilege('authenticated','public.group_keys','INSERT') as group_keys_ins,
  has_table_privilege('authenticated','public.moments','INSERT') as moments_ins,
  has_table_privilege('authenticated','public.moment_likes','DELETE') as moment_likes_del,
  has_table_privilege('authenticated','public.moment_comments','INSERT') as moment_comments_ins,
  has_table_privilege('authenticated','public.profile_secrets','UPDATE') as secrets_upd,
  has_table_privilege('authenticated','public.statuses','INSERT') as statuses_ins,
  has_table_privilege('authenticated','public.status_likes','INSERT') as status_likes_ins,
  has_table_privilege('authenticated','public.status_comments','INSERT') as status_comments_ins,
  has_table_privilege('authenticated','public.temp_convs','UPDATE') as temp_upd,
  has_table_privilege('authenticated','public.conv_burn','UPDATE') as burn_upd,
  has_table_privilege('authenticated','public.conv_wipes','SELECT') as wipes_sel,
  has_table_privilege('authenticated','public.shared_videos','INSERT') as videos_ins,
  has_table_privilege('authenticated','public.site_config','SELECT') as config_sel,
  -- profiles 列級 UPDATE
  has_column_privilege('authenticated','public.profiles','display_name','UPDATE') as p_name,
  has_column_privilege('authenticated','public.profiles','avatar_path','UPDATE') as p_avatar,
  has_column_privilege('authenticated','public.profiles','public_key','UPDATE') as p_key,
  has_column_privilege('authenticated','public.profiles','bio','UPDATE') as p_bio,
  has_column_privilege('authenticated','public.profiles','tchat_id','UPDATE') as p_tchat,
  has_column_privilege('authenticated','public.profiles','pat_suffix','UPDATE') as p_pat,
  has_column_privilege('authenticated','public.profiles','gender','UPDATE') as p_gender,
  has_column_privilege('authenticated','public.profiles','region','UPDATE') as p_region,
  has_column_privilege('authenticated','public.profiles','moments_range','UPDATE') as p_range,
  has_column_privilege('authenticated','public.profiles','media_over_since','UPDATE') as p_media,
  -- 函數 EXECUTE
  has_function_privilege('authenticated','public.redeem_invite_code(text)','EXECUTE') as f_redeem,
  has_function_privilege('authenticated','public.wipe_conversation(uuid)','EXECUTE') as f_wipe,
  has_function_privilege('authenticated','public.burn_expire_message(uuid)','EXECUTE') as f_burn1,
  has_function_privilege('authenticated','public.burn_expire_group_message(uuid)','EXECUTE') as f_burn2,
  has_function_privilege('authenticated','public.set_group_burn(uuid, integer)','EXECUTE') as f_setburn,
  has_function_privilege('authenticated','public.delete_my_account()','EXECUTE') as f_delacct,
  has_function_privilege('authenticated','public.group_set_member_role(uuid, uuid, text)','EXECUTE') as f_role,
  has_function_privilege('anon','public.set_group_burn(uuid, integer)','EXECUTE') as f_setburn_anon_must_be_false;
-- 最後一列應為 false，其餘全 true。再加策略在位檢查：
select policyname, cmd from pg_policies
 where schemaname = 'storage' and tablename = 'objects'
   and policyname in ('chat_images_insert','chat_images_read',
                      'chat_images_update','chat_images_delete');
-- 應回 4 行。
```
