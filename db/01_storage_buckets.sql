-- Sky Guide 数据库结构与策略归档（幂等，可重复执行）
-- 项目 ref: tnuqpcwcrqqsqkmortwt
-- 说明：全部语句使用 IF NOT EXISTS / CREATE OR REPLACE / DROP POLICY IF EXISTS，
--       重跑不会破坏既有数据，也不会因对象已存在而报错。

-- ============ 1. Storage 桶 ============
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('stickers', 'stickers', true, null, null)
on conflict (id) do update set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('avatars', 'avatars', true, null, null)
on conflict (id) do update set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('apk', 'apk', true, null, null)
on conflict (id) do update set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

-- ============ 2. storage.objects 策略 ============
drop policy if exists "stickers_insert_own" on storage.objects;
create policy "stickers_insert_own" on storage.objects for insert to authenticated
  with check (((bucket_id = 'stickers'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)));
drop policy if exists "stickers_select_all" on storage.objects;
create policy "stickers_select_all" on storage.objects for select to authenticated
  using ((bucket_id = 'stickers'::text));
drop policy if exists "stickers_delete_own" on storage.objects;
create policy "stickers_delete_own" on storage.objects for delete to authenticated
  using (((bucket_id = 'stickers'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)));
drop policy if exists "apk_select_all" on storage.objects;
create policy "apk_select_all" on storage.objects for select to public
  using ((bucket_id = 'apk'::text));
drop policy if exists "avatars_select_own" on storage.objects;
create policy "avatars_select_own" on storage.objects for select to authenticated
  using (((bucket_id = 'avatars'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)));
drop policy if exists "avatars_insert_own" on storage.objects;
create policy "avatars_insert_own" on storage.objects for insert to authenticated
  with check (((bucket_id = 'avatars'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)));
drop policy if exists "avatars_update_own" on storage.objects;
create policy "avatars_update_own" on storage.objects for update to authenticated
  using (((bucket_id = 'avatars'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)))
  with check (((bucket_id = 'avatars'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)));
drop policy if exists "avatars_delete_own" on storage.objects;
create policy "avatars_delete_own" on storage.objects for delete to authenticated
  using (((bucket_id = 'avatars'::text) AND ((storage.foldername(name))[1] = (auth.uid())::text)));

