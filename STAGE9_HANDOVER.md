---
AIGC:
    Label: "1"
    ContentProducer: 001191440300708461136T1XGW3
    ProduceID: 1e83267f5daaae613989ca00eb23d612_b3dfe5c5f7f811f1b4df52540072b1e8
    ReservedCode1: 1oN77BWZnPaoe184febGFkgNgJlGK6rLRuFiJO7xEGUpaigtTLYQtzmBIletIbF9SewewxlenaLAOTV2TKs/Y6fugzrg/RNibC5X0cPNp7PtaV12Mbw/bbbHafRLvrftrzPK+Q9to+RyeLNxPpPrt9Cl3ePQ+5R8QL+upsPcuYewny5/Mtc0yYsFY0k=
    ContentPropagator: 001191440300708461136T1XGW3
    PropagateID: 1e83267f5daaae613989ca00eb23d612_b3dfe5c5f7f811f1b4df52540072b1e8
    ReservedCode2: 1oN77BWZnPaoe184febGFkgNgJlGK6rLRuFiJO7xEGUpaigtTLYQtzmBIletIbF9SewewxlenaLAOTV2TKs/Y6fugzrg/RNibC5X0cPNp7PtaV12Mbw/bbbHafRLvrftrzPK+Q9to+RyeLNxPpPrt9Cl3ePQ+5R8QL+upsPcuYewny5/Mtc0yYsFY0k=
---

# Sky Guide 阶段九交接说明

版本：`1.2-stage9`（versionCode = 3）
包名：`com.ethan72.skyguide`
构建类型：debug（用于自测分发）

## 一、本轮交付物

| 项目 | 值 |
|---|---|
| APK 本地路径 | `C:\Users\Administrator\Desktop\sky-guide-stage9.apk` |
| 构建产物 | `app/build/outputs/apk/debug/app-debug.apk`（8,223,923 字节） |
| SHA-256 | `0907CC278AD98B21E28565F3C77902256FF6D6C868084DC55A5447B8EEC37334` |
| 公开直链 | `https://tnuqpcwcrqqsqkmortwt.supabase.co/storage/v1/object/public/apk/sky-guide/sky-guide-stage9.apk` |
| Storage 对象 Key | `apk/sky-guide/sky-guide-stage9.apk`（public 桶 `apk`） |

直链已实测 HTTP 200，`Content-Length` = 8,223,923，`Content-Type` = `application/vnd.android.package-archive`，下载后 SHA-256 与本地文件一致。

## 二、本轮修改内容

### 1. 首页黑底黑字（主题不同步）修复 —— 采用原生注入方案

问题根因：首页是 `assets/www/index.html` 的 H5 页面，首屏脚本按设备本地时间先写死一套深色内联样式（`body{background-color:#07090e}`）。原生 `WebThemeBridge` 只改了 `html[data-theme]`、class 和 `color-scheme`，没有清掉 `body` 上残留的内联深色背景，导致浅色主题下出现"深底 + 黑字"。

修复（`WebThemeBridge.kt`）：
- 注入脚本中同步设置 `root` 与 `body` 的 `background-color` / `color`；
- 对 `body` 使用 `setProperty(..., 'important')`，确保覆盖 H5 内联样式；
- 浅色 `#EEF1F7` / 文字 `#1a1a1a`，深色 `#0f1115` / 文字 `#e8e8e8`。

CDP 实测（`adb forward` + WebView devtools）：
- 浅色：`data-theme=light`，`body` 背景 `rgb(238,241,247)`，文字 `rgb(26,26,26)`
- 深色：`data-theme=dark`，`body` 背景 `rgb(15,17,21)`，文字 `rgb(232,232,232)`

两种模式下页面正文（376~377 字符，含"今日任务/今日季蜡"）均正常渲染，不再出现同色不可读。

### 2. Lint 清零

- `SplashActivity` 的 `onBackPressed()` 覆盖未调用 `super` → 改为 `OnBackPressedDispatcher.addCallback`，行为保持"返回键跳下一页"。
- `themes.xml` 的 `android:windowLightNavigationBar` 需要 API 27 而 minSdk 24 → 从 Splash 主题移除该项。
- `lintDebug` 结果：0 error（113 warning 不阻塞）。

### 3. 数据库脚本归档（`db/`）

新增幂等脚本，可重复执行，不破坏既有数据：

| 文件 | 内容 |
|---|---|
| `01_storage_buckets.sql` | `avatars` / `stickers` / `apk` 三个桶 + `storage.objects` 全部策略 |
| `02_functions_triggers.sql` | `set_my_sky_id`、`delete_my_account` RPC；`guard_sky_id_change`、`guard_profile_role` 触发器 |
| `03_table_rls.sql` | profiles / friends / chat_messages / user_stickers / messages / scores 的 RLS |

三个脚本均已用 `begin … rollback` 在真实库中做过语法与依赖校验，全部执行通过。

### 4. 遗留表越权写入收紧

`public.messages` 原策略为 `INSERT with check (true)`、`SELECT using (true)`，允许匿名用户任意写入。已改为：
- `messages_insert_authenticated`：`to authenticated with check (auth.uid() is not null)`
- `messages_select_authenticated`：`to authenticated using (true)`

当前 App 代码不读写该表（仅遗留留言板），改动不影响现有功能。

### 5. 版本提升

`versionCode 2 → 3`，`versionName 1.1-stage8 → 1.2-stage9`。

## 三、已验证项（模拟器 marvis36 / emulator-5554）

| 项目 | 验证方式 | 结果 |
|---|---|---|
| 构建 | `assembleDebug` + `lintDebug` | BUILD SUCCESSFUL，lint 0 error |
| 安装 | `adb install -r` | Success，`versionName=1.2-stage9`、`versionCode=3` |
| 冷启动链路 | 从 Launcher 图标启动 | `SplashActivity` → `LoginActivity` → 点"暂不登录" → `MainActivity` |
| 首页 H5 渲染 | uiautomator dump + 截图 | 今日任务、季蜡位置、每日任务列表正常，正文 377 字符 |
| 主题跟随系统（浅色） | `cmd uimode night no` + CDP 取 `getComputedStyle` | `data-theme=light`，body `rgb(238,241,247)`，文字 `rgb(26,26,26)` |
| 主题跟随系统（深色） | `cmd uimode night yes` + CDP | `data-theme=dark`，body `rgb(15,17,21)`，文字 `rgb(232,232,232)` |
| 设置内手动切深色 / 浅色 | 设置 → 深色模式三档切换 + CDP 复核 | 三档全部生效，与系统模式联动正确，验证后已恢复"跟随系统" |
| 四 Tab 切换 | 逐个点击 + uiautomator | 首页 / 好友 / 消息 / 我 均正常呈现，无崩溃、无白屏 |
| 未登录态拦截 | uiautomator | 好友、消息提示"需登录"；"我"显示未登录、设置、关于我们、立即登录 |
| 设置页内容 | uiautomator | 深色模式（跟随系统 / 深色 / 浅色）、语言（简体中文）、关于我们 / 免责声明、版本 `1.2-stage9` |
| 开屏返回键 | `input keyevent 4` | `goNext()` 正常跳转 `LoginActivity`，无空白页、无重复压栈 |
| 运行时稳定性 | `logcat -b crash` + AndroidRuntime 过滤 | 崩溃缓冲区为空，无 `FATAL` 记录 |
| 权限状态 | `dumpsys package` | `POST_NOTIFICATIONS` / `READ_MEDIA_IMAGES` / `CAMERA` 均未授予；启动阶段不主动打扰，符合设计（请求发生在登录后的业务路径） |

## 四、待真实账号登录态验证（模拟器可执行，缺账号）

以下项目不是"模拟器做不到"，而是**依赖真实账号登录态或真实推送通道**。按约定不索取、不代填密码，故在交付时标记为待验证；一旦提供测试账号，模拟器 `marvis36` 可继续覆盖第 1~6、8~10 项。

其中设置页的主题（深色 / 浅色 / 跟随系统）、语言、版本号、关于我们已在模拟器完成验证，见第三章。

1. **头像全链路**：相册选图（含 Android 14 部分授权）、拍照、圆形裁剪、上传、各页面即时刷新、换设备后可见。
2. **光遇 ID**：管理员账号可编辑并保存成功；普通账号输入框为只读态，直接调用 RPC 返回 `SKY_ID_ADMIN_ONLY`。
3. **聊天**：引用消息、左滑引用手势、表情/GIF 发送与播放、消息时间分组、emoji 组合字素簇不拆字、会话列表新消息刷新与排序。
4. **好友**：发送申请、接受/拒绝、删除好友后双方列表同步、被删方不能继续发消息。
5. **未读与红点**：消息 Tab 角标随未读数变化，进入会话后清零。
6. **通知**：Android 13+ 权限弹窗、后台收到新消息推送、点击通知进入对应会话（远端推送依赖真实 FCM / 厂商通道，模拟器只能验权限弹窗与本地通知）。
7. **注销账号**：`delete_my_account` 成功后本地会话清空并回到登录页。
8. **二维码**：个人二维码生成、相册选图识别、扫码添加好友。
9. **设置**：修改昵称/签名、修改密码、退出登录（主题、语言、版本、关于我们已在模拟器验证通过）。
10. **开屏返回栈**：多入口进入后返回不出现空白页或重复压栈（单入口冷启动已验，多入口需登录后从通知 / 深链进入）。
11. **真实机型差异**：刘海屏 / 挖孔屏安全区、不同 DPI 下开屏动画、各家 ROM 的通知权限弹窗行为。

## 五、构建方式

```powershell
$env:JAVA_HOME="C:\jdk21\jdk-21.0.2"
cd C:\Android\proj\sky-guide-android
.\gradlew.bat assembleDebug --no-daemon
```

lint：

```powershell
.\gradlew.bat lintDebug --no-daemon
```

## 六、仓库推送状态

本轮交付内容已全部提交并推送到远端 `main`，最终状态：

| 校验项 | 结果 |
|---|---|
| 本地 `HEAD` 与远端 `main` | 完全一致（同一提交哈希） |
| 本地 `HEAD^{tree}` 与远端树 | 一致 |
| 工作区 | 干净，无未提交改动 |

一致性自查命令：

```powershell
git rev-parse HEAD
git rev-parse HEAD^{tree}
git status --short
```

说明：本机到 `github.com:443` 的 git 传输在早期轮次多次被连接重置，推送曾改用 GitHub Git Data API 完成，因此一度出现远端哈希与本地哈希不同但内容一致的情况；后续已通过常规 `git push` 快进推送，本地与远端已完全对齐。

## 七、注意事项

- 仓库不得提交 `local.properties`、`gradle.properties`。
- 访问令牌不落盘、不写进仓库与文档，推送时使用一次性 URL。
- `assets/www` 为 H5 构建产物，主题相关改动优先在原生 `WebThemeBridge` 侧兜底，避免重走 H5 构建链路。
*（内容由AI生成，仅供参考）*
