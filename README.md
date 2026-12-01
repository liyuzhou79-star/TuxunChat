# TuxunChat

TuxunChat 是一个给小圈子用的 Android 聊天 App：界面是熟悉的四栏布局（聊天 / 通讯录 / 发现 / 我），消息走端到端加密，服务器只存密文，看不到聊天内容。

## 特性

- **端到端加密地基**：注册时在手机本地用 libsodium 生成身份密钥，私钥由 Android Keystore 保护、只留在本机，服务器只保存公钥和密文
- **邀请码注册**：用户名 + 密码注册（不绑手机号），用邀请码激活账号，外人进不来
- **恢复密码备份**：私钥可用恢复密码加密备份（PBKDF2 + AES-256-GCM），换手机时靠密码找回
- **公钥指纹核对**：设置里能查看自己的公钥指纹，和好友当面对一对，防冒充
- **申请制好友**：搜用户名或扫码发申请，对方同意才成为好友；通讯录按拼音首字母分组，带字母索引
- **Material 3 Expressive 界面**：紫色主题、大圆角、深色模式、分级震动反馈（设置里可关）
- **后端开源可迁移**：基于 Supabase（Postgres + Auth + Realtime），全部表都开了行级安全（RLS），结构见 `schema.sql`，将来可整套自托管

## 当前进度

v1.5.0 群聊线：可建群（≥2 位好友）、邀请、群管理（群主改名/踢人/解散，成员退群）；群消息端到端加密——每群一把群密钥，逐成员以其公钥封装分发，服务器只存密文与封装副本；踢人后自动轮换群密钥。群聊暂不做逐人已读与消息通知。群功能需服务器先跑 schema-v3.sql，未跑时 App 内如实显示「还差一步」。v1.4.0 的个人资料编辑（改昵称、换头像）、朋友圈封面、EXIF 方向校正、新消息本地通知、微信式时间标签保持不变。v1.3.0 的朋友圈（仅作者与已接受好友可见，靠 RLS 把关，不做端到端——与私聊口径不同，App 内如实说明）、全局搜索与密钥恢复保持不变。v1.2.0 的一对一文字与图片消息全程端到端加密（crypto_box + secretbox）、实时推送、离线补拉、送达/已读回执保持不变。本地只存密文，明文只在内存里出现。

## 构建

- JDK 21，Gradle wrapper 已包含在仓库里
- `./gradlew :app:assembleRelease` 构建发布包（arm64-v8a 与 armeabi-v7a 两个 ABI 分包）
- 构建使用仓库内 `tools/test-signing.keystore` 的固定测试签名（alias `tuxuntest`），保证各版本可以覆盖升级；CI 会校验成品 APK 的证书指纹与这把钥匙一致

## 后端

把 `schema.sql` 在 Supabase 项目的 SQL Editor 里跑一遍即可建好全部表和安全规则；朋友圈与密钥恢复还需要再跑一遍追加的 `schema-v2.sql`（同样可重复运行）。再把项目地址和 publishable 钥匙填进 `app/src/main/java/com/tuxunchat/android/data/SupabaseConfig.kt`。publishable 钥匙是设计上公开的客户端钥匙，数据安全靠服务器端的行级规则把关。

## 许可证

GPLv3，见 `LICENSE`。

## 贡献者

- Tuxun
- museai
