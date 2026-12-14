# db/ 数据库脚本

本目录归档 Sky Guide 的 Supabase 数据库结构，全部脚本**幂等**，可重复执行。

| 文件 | 内容 |
|---|---|
| `01_storage_buckets.sql` | avatars / stickers / apk 三个桶及其 storage.objects 策略 |
| `02_functions_triggers.sql` | `set_my_sky_id`、`delete_my_account` RPC，`guard_sky_id_change`、`guard_profile_role` 触发器 |
| `03_table_rls.sql` | profiles / friends / chat_messages / user_stickers / messages / scores 的 RLS 策略 |

## 关键约束

- 头像对象路径固定 `avatars/<uid>/avatar_<时间戳>.<ext>`，Storage 策略用 `storage.foldername(name)[1] = auth.uid()::text` 校验归属。
- `profiles.role` 与 `profiles.sky_id` 只能通过触发器/RPC 修改：普通用户直接 `update` 会被 `guard_*` 触发器拦截。
- `sky_id` 仅管理员可改，普通用户只读。
- apk 桶公开只读，供客户端检查更新。

## 执行方式

Supabase Dashboard → SQL Editor 逐个粘贴执行，或使用 Management API：

```
POST https://api.supabase.com/v1/projects/<ref>/database/query
{ "query": "<脚本内容>" }
```
