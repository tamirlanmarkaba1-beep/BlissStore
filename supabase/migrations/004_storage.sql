-- BlissStore: бакеты и политики. Путь файла всегда <company_id>/<имя>
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('bs-app-icons', 'bs-app-icons', true, 2097152, array['image/png','image/jpeg','image/webp']),
  ('bs-apk-files', 'bs-apk-files', false, 52428800, array['application/vnd.android.package-archive'])
on conflict (id) do update set public = excluded.public,
  file_size_limit = excluded.file_size_limit, allowed_mime_types = excluded.allowed_mime_types;

create or replace function public.bs_owns_folder(p_name text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from bs_companies where id::text = split_part(p_name, '/', 1) and owner_id = auth.uid());
$$;
create or replace function public.bs_apk_is_public(p_name text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from bs_apps where apk_path = p_name and status = 'approved');
$$;
create or replace function public.bs_file_in_use(p_name text) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from bs_apps where apk_path = p_name or icon_path = p_name)
      or exists (select 1 from bs_companies where logo_path = p_name);
$$;

-- UPDATE-политик нет намеренно: одобренный APK нельзя подменить
create policy bliss_upload on storage.objects for insert to authenticated with check (
  bucket_id in ('bs-app-icons','bs-apk-files') and public.bs_owns_folder(name)
  and (bucket_id <> 'bs-apk-files' or lower(name) like '%.apk'));

create policy bliss_apk_read_public on storage.objects for select to anon, authenticated using (
  bucket_id = 'bs-apk-files' and public.bs_apk_is_public(name));
create policy bliss_files_read_own on storage.objects for select to authenticated using (
  bucket_id in ('bs-app-icons','bs-apk-files') and (public.bs_owns_folder(name) or public.bs_is_moderator()));

create policy bliss_delete on storage.objects for delete to authenticated using (
  bucket_id in ('bs-app-icons','bs-apk-files') and not public.bs_file_in_use(name)
  and (public.bs_owns_folder(name) or public.bs_is_owner()));
