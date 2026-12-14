-- Sky Guide 数据库函数与触发器归档（幂等，可重复执行）
-- 项目 ref: tnuqpcwcrqqsqkmortwt

-- ============ 1. 业务函数（RPC / 触发器） ============

-- set_my_sky_id
CREATE OR REPLACE FUNCTION public.set_my_sky_id(p_sky_id text)
 RETURNS profiles
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_email text;
  v_value text := btrim(coalesce(p_sky_id, ''));
  v_row public.profiles;
begin
  if v_uid is null then
    raise exception 'AUTH_REQUIRED' using errcode = '42501';
  end if;

  select lower(u.email) into v_email from auth.users u where u.id = v_uid;
  if v_email is distinct from 'root@sky.com' then
    raise exception 'SKY_ID_ADMIN_ONLY' using errcode = '42501';
  end if;

  if v_value = '' then
    raise exception 'SKY_ID_EMPTY' using errcode = '22023';
  end if;
  if v_value !~ '^[A-Za-z0-9_]{2,32}$' then
    raise exception 'SKY_ID_INVALID' using errcode = '22023';
  end if;

  if exists (
    select 1 from public.profiles p
    where lower(p.sky_id) = lower(v_value) and p.id <> v_uid
  ) then
    raise exception 'SKY_ID_TAKEN' using errcode = '23505';
  end if;

  update public.profiles set sky_id = v_value where id = v_uid returning * into v_row;
  if v_row.id is null then
    raise exception 'PROFILE_NOT_FOUND' using errcode = 'P0002';
  end if;
  return v_row;
end;
$function$;

-- delete_my_account
CREATE OR REPLACE FUNCTION public.delete_my_account()
 RETURNS void
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'storage'
AS $function$
declare
  uid uuid := auth.uid();
begin
  if uid is null then
    raise exception 'not authenticated';
  end if;

  delete from storage.objects where owner = uid;
  delete from public.chat_messages where sender_id = uid or receiver_id = uid;
  delete from public.friends where user_id = uid or friend_id = uid;
  delete from public.user_stickers where user_id = uid;
  delete from public.profiles where id = uid;
  delete from auth.users where id = uid;
end;
$function$;

-- guard_sky_id_change
CREATE OR REPLACE FUNCTION public.guard_sky_id_change()
 RETURNS trigger
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'auth'
AS $function$
declare
  is_admin boolean;
  old_val text;
begin
  if new.sky_id is not distinct from old.sky_id then
    return new;
  end if;

  -- ç©ºå¼/åå²èå¼åè®¸è¡¥å½ä¸æ¬¡ï¼ç®¡çåé¦æ¬¡è®¾ç½®ä¹èµ°è¿éï¼
  old_val := lower(btrim(coalesce(old.sky_id, '')));
  if old_val = '' or old_val = 'null' or old_val = 'undefined' then
    return new;
  end if;

  select exists(
    select 1 from auth.users u
    where u.id = auth.uid() and lower(u.email) = 'root@sky.com'
  ) into is_admin;

  if not is_admin then
    raise exception 'SKY_ID_IMMUTABLE' using errcode = '42501';
  end if;
  return new;
end;
$function$;

-- guard_profile_role
CREATE OR REPLACE FUNCTION public.guard_profile_role()
 RETURNS trigger
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public'
AS $function$
DECLARE v_email text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF coalesce(NEW.role,'user') <> 'user' THEN
      SELECT email INTO v_email FROM auth.users WHERE id = auth.uid();
      IF lower(coalesce(v_email,'')) <> 'root@sky.com' THEN
        RAISE EXCEPTION 'ROLE_FORBIDDEN' USING ERRCODE = '42501';
      END IF;
    END IF;
    RETURN NEW;
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.role IS DISTINCT FROM OLD.role THEN
    SELECT email INTO v_email FROM auth.users WHERE id = auth.uid();
    IF lower(coalesce(v_email,'')) <> 'root@sky.com' THEN
      RAISE EXCEPTION 'ROLE_FORBIDDEN' USING ERRCODE = '42501';
    END IF;
  END IF;
  RETURN NEW;
END $function$;

-- ============ 2. profiles 防护触发器 ============

drop trigger if exists profiles_guard_role on public.profiles;
CREATE TRIGGER profiles_guard_role BEFORE INSERT OR UPDATE ON public.profiles FOR EACH ROW EXECUTE FUNCTION guard_profile_role();

drop trigger if exists profiles_guard_sky_id on public.profiles;
CREATE TRIGGER profiles_guard_sky_id BEFORE UPDATE OF sky_id ON public.profiles FOR EACH ROW EXECUTE FUNCTION guard_sky_id_change();

