-- BlissStore 005: APK по внешней ссылке (для файлов больше 50 МБ) и публикация только владельцем

-- бесплатный Supabase не принимает файлы больше 50 МБ
update storage.buckets set file_size_limit = 52428800 where id = 'bs-apk-files';

alter table public.bs_apps add column if not exists apk_url text
  check (apk_url is null or apk_url ~ '^https://[^[:space:]]+$');
alter table public.bs_apps alter column apk_path drop not null;
alter table public.bs_apps drop constraint if exists bs_apps_source_chk;
alter table public.bs_apps add constraint bs_apps_source_chk check ((apk_path is null) <> (apk_url is null));

-- витрину нужно пересоздать, чтобы в ней появился apk_url
drop view if exists public.bs_apps_catalog;
create view public.bs_apps_catalog with (security_invoker = true) as
  select a.*, c.name as company_name, c.is_verified as company_verified
  from public.bs_apps a join public.bs_companies c on c.id = a.company_id;
revoke all on public.bs_apps_catalog from anon, authenticated;
grant select on public.bs_apps_catalog to anon, authenticated;

drop function if exists public.bs_submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,text);

create or replace function public.bs_submit_app(
  p_id uuid, p_company uuid, p_name text, p_package text, p_short text, p_description text,
  p_category text, p_icon_path text, p_apk_path text, p_apk_url text, p_apk_size bigint,
  p_version_name text, p_version_code bigint, p_sha256 text, p_cert_sha256 text
) returns uuid language plpgsql security definer set search_path = public as $$
declare
  v_old bs_apps%rowtype; v_size bigint; v_id uuid; v_is_owner boolean; v_new boolean;
begin
  perform bs_require_user();
  if not bs_owns_company(p_company) then raise exception 'Это не ваша компания'; end if;
  select is_owner_company into v_is_owner from bs_companies where id = p_company;
  -- Магазин «всё от одного автора». Чтобы разрешить публикацию всем, удалите эти 3 строки.
  if not v_is_owner then
    raise exception 'Публиковать приложения может только tomatik Ltd.';
  end if;
  if (p_apk_path is null) = (p_apk_url is null) then
    raise exception 'Укажите либо файл, либо ссылку на APK';
  end if;
  if p_icon_path is not null and p_icon_path not like p_company::text || '/%' then
    raise exception 'Неверный путь иконки';
  end if;

  if p_apk_path is not null then
    if p_apk_path not like p_company::text || '/%' or lower(p_apk_path) not like '%.apk' then
      raise exception 'Принимаются только файлы .apk из папки компании';
    end if;
    select (metadata->>'size')::bigint into v_size from storage.objects
      where bucket_id = 'bs-apk-files' and name = p_apk_path;
    if v_size is null then raise exception 'APK не найден в хранилище'; end if;
  else
    if p_apk_url !~ '^https://[^[:space:]]+$'
       or lower(split_part(split_part(p_apk_url, '#', 1), '?', 1)) not like '%.apk' then
      raise exception 'Ссылка должна быть https и вести на файл .apk';
    end if;
    if p_apk_size is null or p_apk_size <= 0 then raise exception 'Не указан размер файла'; end if;
    v_size := p_apk_size;
  end if;

  if p_id is null then
    insert into bs_apps (company_id, name, package_name, short_desc, description, category, icon_path,
      apk_path, apk_url, apk_size, version_name, version_code, sha256, cert_sha256, status)
    values (p_company, btrim(p_name), p_package, p_short, p_description, p_category, p_icon_path,
      p_apk_path, p_apk_url, v_size, p_version_name, p_version_code, p_sha256, p_cert_sha256, 'approved')
    returning id into v_id;
  else
    select * into v_old from bs_apps where id = p_id and company_id = p_company for update;
    if not found then raise exception 'Приложение не найдено'; end if;
    if v_old.package_name <> p_package then raise exception 'Имя пакета менять нельзя'; end if;
    v_new := coalesce(p_apk_path, p_apk_url) is distinct from coalesce(v_old.apk_path, v_old.apk_url);
    if v_new and p_version_code <= v_old.version_code then
      raise exception 'versionCode должен быть больше %', v_old.version_code;
    end if;
    if not v_new and (p_version_code <> v_old.version_code or p_sha256 <> v_old.sha256) then
      raise exception 'Данные не соответствуют загруженному APK';
    end if;
    if v_old.cert_sha256 <> '' and p_cert_sha256 <> v_old.cert_sha256 then
      raise exception 'APK подписан другим ключом';
    end if;
    update bs_apps set name = btrim(p_name), short_desc = p_short, description = p_description,
      category = p_category, icon_path = p_icon_path, apk_path = p_apk_path, apk_url = p_apk_url,
      apk_size = v_size, version_name = p_version_name, version_code = p_version_code, sha256 = p_sha256,
      status = 'approved', reject_reason = null, updated_at = now()
    where id = p_id;
    v_id := p_id;
  end if;
  return v_id;
end $$;

-- при модерации сравниваем «источник» файла: путь в хранилище или ссылку
create or replace function public.bs_moderate_app(p_app uuid, p_approve boolean, p_reason text, p_apk_path text)
returns void language plpgsql security definer set search_path = public as $$
declare v bs_apps%rowtype;
begin
  perform bs_require_user();
  if not bs_is_moderator() then raise exception 'Нет прав модератора'; end if;
  select * into v from bs_apps where id = p_app for update;
  if not found then raise exception 'Приложение не найдено'; end if;
  if bs_owns_company(v.company_id) and not bs_is_owner() then raise exception 'Нельзя модерировать своё приложение'; end if;
  if coalesce(v.apk_path, v.apk_url) is distinct from p_apk_path then
    raise exception 'Разработчик обновил файл, откройте заявку заново';
  end if;
  if not p_approve and coalesce(btrim(p_reason), '') = '' then raise exception 'Укажите причину отказа'; end if;
  update bs_apps set status = case when p_approve then 'approved' else 'rejected' end,
    reject_reason = case when p_approve then null else btrim(p_reason) end, updated_at = now()
  where id = p_app;
  perform bs_log_action(case when p_approve then 'app_approve' else 'app_reject' end, 'app', p_app,
    jsonb_build_object('name', v.name, 'reason', p_reason));
end $$;

revoke execute on function public.bs_submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,bigint,text,text) from public, anon;
grant execute on function public.bs_submit_app(uuid,uuid,text,text,text,text,text,text,text,text,bigint,text,bigint,text,text) to authenticated;
