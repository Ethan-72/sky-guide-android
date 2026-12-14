---
AIGC:
    Label: "1"
    ContentProducer: 001191440300708461136T1XGW3
    ProduceID: 1e83267f5daaae613989ca00eb23d612_34dfc498f7ec11f1b4df52540072b1e8
    ReservedCode1: 70moyMLYWh0zlQChGWYErywZtgW07nqdFsLZVPCOGM2Dke4/TyoIVqINRlAd9jVzomriilL5RUWsBwvoYOa5qGJSTerNkaUlB7bNGGLMoFDDgEUcCkCwbfxrYXBe7lX67/vI6Lpuse0vFs8YjvynQ+3+CoP0nGnmE9jQNgWlp/G075q/k4C3IoSr9YQ=
    ContentPropagator: 001191440300708461136T1XGW3
    PropagateID: 1e83267f5daaae613989ca00eb23d612_34dfc498f7ec11f1b4df52540072b1e8
    ReservedCode2: 70moyMLYWh0zlQChGWYErywZtgW07nqdFsLZVPCOGM2Dke4/TyoIVqINRlAd9jVzomriilL5RUWsBwvoYOa5qGJSTerNkaUlB7bNGGLMoFDDgEUcCkCwbfxrYXBe7lX67/vI6Lpuse0vFs8YjvynQ+3+CoP0nGnmE9jQNgWlp/G075q/k4C3IoSr9YQ=
---

# Sky Guide 阶段八 交付与交接说明

- 版本：versionCode 2 / versionName 1.1-stage8
- 包名：com.ethan72.skyguide
- 仓库：https://github.com/Ethan-72/sky-guide-android （main）
- 技术栈：Kotlin + XML（未使用 Compose），Supabase 后端 ref `tnuqpcwcrqqsqkmortwt`
- 构建：`JAVA_HOME=C:\jdk21\jdk-21.0.2`，`gradlew.bat assembleDebug --no-daemon`
- 安装包：`sky-guide-stage8-overnight.apk`，公开直链
  `https://tnuqpcwcrqqsqkmortwt.supabase.co/storage/v1/object/public/apk/sky-guide-stage8-overnight.apk`

## 本轮功能状态

| 模块 | 状态 | 实现要点 |
| --- | --- | --- |
| 头像相册选择 + 1:1 裁剪 + 压缩上传 | 完成 | `PickVisualMedia`/`ACTION_PICK` → `AvatarCropActivity`（512px，质量 90，EXIF 旋转）→ `avatars/<uid>/` 上传并 PATCH `profiles` |
| 管理员补录光遇 ID | 完成 | 仅 `root@sky.com` 可编辑，走 `set_my_sky_id` RPC；DB 侧唯一索引 `profiles_sky_id_key` + `guard_sky_id_change` 触发器 |
| 角色防提权 | 完成 | 新增 `guard_profile_role()` 触发器，INSERT/UPDATE 时 role 变更仅管理员可写 |
| 聊天引用 / 表情 / GIF | 完成 | 左滑引用（位移限幅）、贴纸引用跨端使用 `[表情]` 占位、发送后清空输入与引用 |
| 好友删除后禁止继续聊天 | 完成 | `isAcceptedFriend` 校验；非好友禁用输入并提示 |
| 消息页未读 | 完成 | `ReadMarks` 已读水位 + 会话红点 + 底部「消息」Tab 角标（进入会话清零） |
| 通知 | 完成 | `MessageNotifier`：前台横幅、后台通知、点击进聊天、同会话不提醒 |
| 设置 / 深色模式 / 注销 | 完成 | 三选项持久化（`ThemePrefs`）+ 进程启动应用；红色注销按钮二次确认并调用 `delete_my_account` |
| 二维码 / 扫一扫 | 完成 | 保存到 Pictures/SkyGuide；扫码页支持相机与「从相册识别」本地 zxing 硬解 |
| 开屏 | 完成 | 仅首次启动播放动画，`goNext` 幂等 + 5 秒兜底，`onDestroy` 取消动画 |
| 底部导航 | 完成 | 顺序：首页 / 好友 / 消息 / 我 |

## 数据库现状

- 启用 RLS 的表：`profiles`、`friends`、`chat_messages`、`user_stickers`、`scores`、`messages`
- 存储策略：`avatars`（仅本人目录）、`stickers`（本人写、全员读）、`apk`（全员读）
- 函数：`delete_my_account`、`set_my_sky_id`、`guard_sky_id_change`、`guard_profile_role`

## 已知限制（需真机复核）

- 所有改动只做了编译验证，尚未在真机/模拟器上逐屏点测。
- 相册二维码识别的成功率受图片清晰度影响，模糊截图可能识别失败（已给提示，不崩溃）。
- 未提交 `local.properties`、`gradle.properties`、任何密钥与令牌。
*（内容由AI生成，仅供参考）*
