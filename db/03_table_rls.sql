-- Sky Guide 数据库结构与策略归档（幂等，可重复执行）
-- 项目 ref: tnuqpcwcrqqsqkmortwt
-- 说明：全部语句使用 IF NOT EXISTS / CREATE OR REPLACE / DROP POLICY IF EXISTS，
--       重跑不会破坏既有数据，也不会因对象已存在而报错。

-- ============ 业务表 RLS 策略 ============

alter table public.profiles      enable row level security;
alter table public.friends       enable row level security;
alter table public.chat_messages enable row level security;
alter table public.user_stickers enable row level security;
alter table public.messages      enable row level security;
alter table public.scores        enable row level security;

drop policy if exists "messages_delete_admin" on public.messages;
create policy "messages_delete_admin" on public.messages for delete to public
  using (((auth.jwt() ->> 'email'::text) = 'root@sky.com'::text));
drop policy if exists "scores_select_all" on public.scores;
create policy "scores_select_all" on public.scores for select to public
  using (true);
drop policy if exists "scores_insert_own" on public.scores;
create policy "scores_insert_own" on public.scores for insert to authenticated
  with check ((auth.uid() = user_id));
drop policy if exists "scores_delete_own" on public.scores;
create policy "scores_delete_own" on public.scores for delete to authenticated
  using ((auth.uid() = user_id));
drop policy if exists "profiles_insert_own" on public.profiles;
create policy "profiles_insert_own" on public.profiles for insert to authenticated
  with check ((auth.uid() = id));
drop policy if exists "friends_select_involved" on public.friends;
create policy "friends_select_involved" on public.friends for select to authenticated
  using (((auth.uid() = user_id) OR (auth.uid() = friend_id)));
drop policy if exists "friends_insert_as_sender" on public.friends;
create policy "friends_insert_as_sender" on public.friends for insert to authenticated
  with check ((auth.uid() = user_id));
drop policy if exists "friends_update_involved" on public.friends;
create policy "friends_update_involved" on public.friends for update to authenticated
  using (((auth.uid() = user_id) OR (auth.uid() = friend_id)))
  with check (((auth.uid() = user_id) OR (auth.uid() = friend_id)));
drop policy if exists "profiles_select_all" on public.profiles;
create policy "profiles_select_all" on public.profiles for select to authenticated
  using (true);
drop policy if exists "profiles_update_own" on public.profiles;
create policy "profiles_update_own" on public.profiles for update to authenticated
  using ((auth.uid() = id));
drop policy if exists "chat_messages_select_participants" on public.chat_messages;
create policy "chat_messages_select_participants" on public.chat_messages for select to authenticated
  using (((auth.uid() = sender_id) OR (auth.uid() = receiver_id)));
drop policy if exists "chat_messages_insert_as_sender" on public.chat_messages;
create policy "chat_messages_insert_as_sender" on public.chat_messages for insert to authenticated
  with check ((auth.uid() = sender_id));
drop policy if exists "friends_delete_own" on public.friends;
create policy "friends_delete_own" on public.friends for delete to authenticated
  using (((auth.uid() = user_id) OR (auth.uid() = friend_id)));
drop policy if exists "chat_messages_select_own" on public.chat_messages;
create policy "chat_messages_select_own" on public.chat_messages for select to authenticated
  using (((auth.uid() = sender_id) OR (auth.uid() = receiver_id)));
drop policy if exists "user_stickers_select_own" on public.user_stickers;
create policy "user_stickers_select_own" on public.user_stickers for select to authenticated
  using ((auth.uid() = user_id));
drop policy if exists "user_stickers_insert_own" on public.user_stickers;
create policy "user_stickers_insert_own" on public.user_stickers for insert to authenticated
  with check ((auth.uid() = user_id));
drop policy if exists "user_stickers_delete_own" on public.user_stickers;
create policy "user_stickers_delete_own" on public.user_stickers for delete to authenticated
  using ((auth.uid() = user_id));

-- 遗留留言表：禁止匿名写入，仅登录用户可读写
drop policy if exists messages_insert_authenticated on public.messages;
create policy messages_insert_authenticated on public.messages for insert to authenticated
  with check (auth.uid() is not null);
drop policy if exists messages_select_authenticated on public.messages;
create policy messages_select_authenticated on public.messages for select to authenticated
  using (true);
