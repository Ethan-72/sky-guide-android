# Sky Guide（光遇助手）

一个基于 Kotlin + XML View 的 Android 客户端，包名 `com.ethan72.skyguide`，后端使用 Supabase（Postgres + Auth + Storage + Realtime）。

## 版本

- 当前版本：`1.2-stage9`（versionCode = 3）
- 最低系统：Android 7.0（minSdk 24）
- 目标系统：Android 15（targetSdk 36）
- 技术栈：Kotlin + XML View（不使用 Compose）、OkHttp、Glide、ZXing

## 功能模块

| 模块 | 说明 |
|---|---|
| 首页 | 本地 H5（`assets/www`）承载的每日任务页，原生 `WebThemeBridge` 负责浅色/深色主题同步 |
| 好友 | 好友申请 / 接受 / 拒绝 / 删除，好友详情页 |
| 消息 | 一对一聊天、引用消息、表情与 GIF、消息时间分组、会话列表未读角标 |
| 我的 | 头像（相册 / 拍照 / 圆形裁剪）、昵称、签名、光遇 ID、个人二维码 |
| 扫码 | 相机扫码与相册选图识别，识别 `SKYGUIDE:` 前缀名片后直接发好友申请 |
| 设置 | 账号安全、通知开关、清理缓存、退出登录、注销账号 |
| 通知 | 本地通知通道 + Supabase Realtime 长连接驱动的新消息提醒 |

## 目录结构

```
app/src/main/java/com/ethan72/skyguide/   业务代码（Activity / Fragment / Adapter / API）
app/src/main/assets/www/                  首页 H5 构建产物
app/src/main/res/                         布局、字符串、主题
db/                                       Supabase 数据库结构与策略（幂等脚本）
STAGE9_HANDOVER.md                        当前阶段交接说明
```

## 构建

```powershell
$env:JAVA_HOME="C:\jdk21\jdk-21.0.2"
.\gradlew.bat assembleDebug --no-daemon
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

## 数据库

`db/` 目录下为可直接重跑的幂等 SQL，执行顺序：

1. `01_storage_buckets.sql`
2. `02_functions_triggers.sql`
3. `03_table_rls.sql`

详见 `db/README.md`。

## 权限说明

| 权限 | 用途 |
|---|---|
| `INTERNET` | 后端通信 |
| `CAMERA` | 扫一扫 |
| `POST_NOTIFICATIONS` | 新消息通知（Android 13+） |
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VISUAL_USER_SELECTED` | 选头像、相册选图识别二维码（Android 13+，含部分授权） |

## 约定

- 不提交 `local.properties`、`gradle.properties`。
- 访问令牌不落盘、不写入仓库与文档。
- 首页主题问题优先在原生 `WebThemeBridge` 侧兜底修复，避免重走 H5 构建链路。
