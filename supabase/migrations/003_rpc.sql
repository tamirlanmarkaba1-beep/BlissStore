-- BlissStore: все изменения с проверкой роли на сервере
create or replace function public.bs_require_user() returns uuid
language plpgsql stable as $$
begin
  if auth.uid() is null then raise exception 'Нужно войти в аккаунт'; end if;
  return auth.uid();
end $$;

create or replace function public.bs_log_action(p_action text, p_type text, p_target uuid, p_details jsonb)
returns void language sql security definer set search_path = public as $$
  insert into bs_moderation_logs (actor_id, action, target_type, target_id, details)
  values (auth.uid(), p_action, p_type, p_target, p_details);
$$;

create or replace function public.bs_my_permissions() returns json
language sql stable security definer set search_path = public as $$
  select json_build_object('is_owner', public.bs_is_owner(), 'is_moderator', public.bs_is_moderator());
$$;

create or replace function public.bs_submit_app(
  p_id uuid, p_company uuid, p_name text, p_package text, p_short text, p_description text,
  p_category text, p_icon_path text, p_apk_path text, p_version_name text,
  p_version_code bigint, p_sha256 text, p_cert_sha256 text
) returns uuid language plpgsql security definer set search_path = public as $$
declare
  v_old bs_apps%rowtype; v_size bigint; v_status text; v_id uuid;
begin
  perform bs_require_user();
  if not bs_owns_company(p_company) then raise exception 'Это не ваша компания'; end if;
  if p_apk_path is null or p_apk_path not like p_company::text || '/%' or lower(p_apk_path) not like '%.apk' then
    raise exception 'Принимаются только файлы .apk из папки компании';
  end if;
  if p_icon_path is not null and p_icon_path not like p_company::text || '/%' then
    raise exception 'Неверный путь иконки';
  end if;
  select (metadata->>'size')::bigint into v_size from storage.objects
    where bucket_id = 'bs-apk-files' and name = p_apk_path;
  if v_size is null then raise exception 'APK не найден в хранилище'; end if;
  select case when is_owner_company then 'approved' else 'pending' end into v_status
    from bs_companies where id = p_company;

  if p_id is null then
    insert into bs_apps (company_id, name, package_name, short_desc, description, category, icon_path,
      apk_path, apk_size, version_name, version_code, sha256, cert_sha256, status)
    values (p_company, btrim(p_name), p_package, p_short, p_description, p_category, p_icon_path,
      p_apk_path, v_size, p_version_name, p_version_code, p_sha256, p_cert_sha256, v_status)
    returning id into v_id;
  else
    select * into v_old from bs_apps where id = p_id and company_id = p_company for update;
    if not found then raise exception 'Приложение не найдено'; end if;
    if v_old.package_name <> p_package then raise exception 'Имя пакета менять нельзя'; end if;
    if p_apk_path <> v_old.apk_path and p_version_code <= v_old.version_code then
      raise exception 'versionCode должен быть больше %', v_old.version_code;
    end if;
    if p_apk_path = v_old.apk_path and (p_version_code <> v_old.version_code or p_sha256 <> v_old.sha256) then
      raise exception 'Данные не соответствуют загруженному APK';
    end if;
    if v_old.cert_sha256 <> '' and p_cert_sha256 <> v_old.cert_sha256 then
      raise exception 'APK подписан другим ключом';
    end if;
    update bs_apps set name = btrim(p_name), short_desc = p_short, description = p_description,
      category = p_category, icon_path = p_icon_path, apk_path = p_apk_path, apk_size = v_size,
      version_name = p_version_name, version_code = p_version_code, sha256 = p_sha256,
      status = v_status, reject_reason = null, updated_at = now()
    where id = p_id;
    v_id := p_id;
  end if;
  return v_id;
end $$;

-- approve / reject
create or replace function public.bs_moderate_app(p_app uuid, p_approve boolean, p_reason text, p_apk_path text)
returns void language plpgsql security definer set search_path = public as $$
declare v bs_apps%rowtype;
begin
  perform bs_require_user();
  if not bs_is_moderator() then raise exception 'Нет прав модератора'; end if;
  select * into v from bs_apps where id = p_app for update;
  if not found then raise exception 'Приложение не найдено'; end if;
  if bs_owns_company(v.company_id) and not bs_is_owner() then raise exception 'Нельзя модерировать своё приложение'; end if;
  -- защита от подмены версии, пока модератор смотрел старую
  if v.apk_path <> p_apk_path then raise exception 'Разработчик обновил файл, откройте заявку заново'; end if;
  if not p_approve and coalesce(btrim(p_reason), '') = '' then raise exception 'Укажите причину отказа'; end if;
  update bs_apps set status = case when p_approve then 'approved' else 'rejected' end,
    reject_reason = case when p_approve then null else btrim(p_reason) end, updated_at = now()
  where id = p_app;
  perform bs_log_action(case when p_approve then 'app_approve' else 'app_reject' end, 'app', p_app,
    jsonb_build_object('name', v.name, 'reason', p_reason));
end $$;

-- свои приложения удаляет компания, чужие только владелец магазина
create or replace function public.bs_delete_app(p_app uuid, p_reason text)
returns json language plpgsql security definer set search_path = public as $$
declare v bs_apps%rowtype;
begin
  perform bs_require_user();
  select * into v from bs_apps where id = p_app for update;
  if not found then raise exception 'Приложение не найдено'; end if;
  if not (bs_owns_company(v.company_id) or bs_is_owner()) then raise exception 'Нет прав на удаление'; end if;
  delete from bs_apps where id = p_app;
  perform bs_log_action('app_delete', 'app', p_app,
    jsonb_build_object('name', v.name, 'package', v.package_name, 'company_id', v.company_id, 'reason', p_reason));
  return json_build_object('apk_path', v.apk_path, 'icon_path', v.icon_path);
end $$;

create or replace function public.bs_set_moderator(p_company uuid, p_enabled boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform bs_require_user();
  if not bs_is_owner() then raise exception 'Только tomatik Ltd. управляет модераторами'; end if;
  if p_enabled then
    insert into bs_company_moderators (company_id, granted_by) values (p_company, auth.uid()) on conflict do nothing;
  else
    delete from bs_company_moderators where company_id = p_company;
  end if;
  perform bs_log_action(case when p_enabled then 'moderator_grant' else 'moderator_revoke' end, 'company', p_company, '{}');
end $$;

create or replace function public.bs_set_verified(p_company uuid, p_verified boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform bs_require_user();
  if not bs_is_owner() then raise exception 'Галочку выдаёт только tomatik Ltd.'; end if;
  update bs_companies set is_verified = p_verified where id = p_company;
  if not found then raise exception 'Компания не найдена'; end if;
  perform bs_log_action(case when p_verified then 'verify_grant' else 'verify_revoke' end, 'company', p_company, '{}');
end $$;

create or replace function public.bs_submit_verification(p_company uuid, p_message text)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform bs_require_user();
  if not bs_owns_company(p_company) then raise exception 'Это не ваша компания'; end if;
  if exists (select 1 from bs_companies where id = p_company and is_verified) then
    raise exception 'Галочка уже есть';
  end if;
  if exists (select 1 from bs_verification_requests where company_id = p_company and status = 'pending') then
    raise exception 'Заявка уже на рассмотрении';
  end if;
  insert into bs_verification_requests (company_id, message) values (p_company, coalesce(p_message, ''));
end $$;

create or replace function public.bs_review_verification(p_request uuid, p_approve boolean, p_note text)
returns void language plpgsql security definer set search_path = public as $$
declare v_company uuid;
begin
  perform bs_require_user();
  if not bs_is_owner() then raise exception 'Заявки решает только tomatik Ltd.'; end if;
  update bs_verification_requests set status = case when p_approve then 'approved' else 'rejected' end,
    review_note = p_note, reviewed_by = auth.uid(), reviewed_at = now()
  where id = p_request and status = 'pending' returning company_id into v_company;
  if v_company is null then raise exception 'Заявка уже обработана'; end if;
  if p_approve then perform bs_set_verified(v_company, true); end if;
  perform bs_log_action(case when p_approve then 'request_approve' else 'request_reject' end, 'request', p_request,
    jsonb_build_object('note', p_note));
end $$;

create or replace function public.bs_rate_app(p_app uuid, p_stars int)
returns void language plpgsql security definer set search_path = public as $$
declare v_company uuid;
begin
  perform bs_require_user();
  select company_id into v_company from bs_apps where id = p_app and status = 'approved' for update;
  if v_company is null then raise exception 'Приложение не найдено'; end if;
  if bs_owns_company(v_company) then raise exception 'Нельзя оценить своё приложение'; end if;
  insert into bs_app_ratings values (p_app, auth.uid(), p_stars)
    on conflict (app_id, user_id) do update set stars = excluded.stars;
  update bs_apps set rating = (select round(avg(stars), 1) from bs_app_ratings where app_id = p_app),
    rating_count = (select count(*) from bs_app_ratings where app_id = p_app)
  where id = p_app;
end $$;

create or replace function public.bs_register_download(p_app uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  if auth.uid() is null then return; end if;
  insert into bs_app_downloads select id, auth.uid() from bs_apps where id = p_app and status = 'approved'
    on conflict do nothing;
  if found then update bs_apps set downloads = downloads + 1 where id = p_app; end if;
end $$;

-- Выполняется ТОЛЬКО из SQL Editor: назначает аккаунт владельцем магазина
create or replace function public.bs_bootstrap_owner(p_email text)
returns uuid language plpgsql security definer set search_path = public as $$
declare v_user uuid; v_id uuid;
begin
  select id into v_user from auth.users where lower(email) = lower(p_email) and email_confirmed_at is not null;
  if v_user is null then raise exception 'Подтверждённый аккаунт % не найден. Сначала зарегистрируйтесь в приложении', p_email; end if;
  if exists (select 1 from bs_companies where is_owner_company) then raise exception 'Владелец уже назначен'; end if;
  insert into bs_companies (owner_id, name, is_verified, is_owner_company)
    values (v_user, 'tomatik Ltd.', true, true) returning id into v_id;
  return v_id;
end $$;

revoke execute on function public.bs_log_action(text,text,uuid,jsonb) from public, anon, authenticated;
revoke execute on function public.bs_bootstrap_owner(text) from public, anon, authenticated;

revoke execute on function
  public.bs_submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,text),
  public.bs_moderate_app(uuid,boolean,text,text), public.bs_delete_app(uuid,text),
  public.bs_set_moderator(uuid,boolean), public.bs_set_verified(uuid,boolean),
  public.bs_submit_verification(uuid,text), public.bs_review_verification(uuid,boolean,text),
  public.bs_rate_app(uuid,int)
from public, anon;
grant execute on function
  public.bs_submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,text),
  public.bs_moderate_app(uuid,boolean,text,text), public.bs_delete_app(uuid,text),
  public.bs_set_moderator(uuid,boolean), public.bs_set_verified(uuid,boolean),
  public.bs_submit_verification(uuid,text), public.bs_review_verification(uuid,boolean,text),
  public.bs_rate_app(uuid,int)
to authenticated;
