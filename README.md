# BlissStore

Магазин приложений: Kotlin, Jetpack Compose, Material 3, Supabase.

## 1. База (один раз)
1. Supabase → SQL Editor → вставить весь `supabase/ALL_IN_ONE.sql` → Run.
   (то же самое по файлам: `supabase/migrations/001…004`)
2. Authentication → Providers → Email. Для проверки можно выключить «Confirm email».
3. Установить приложение, зарегистрироваться почтой владельца.
4. В SQL Editor выполнить: `select bootstrap_owner('ваша@почта');`
   Создастся компания «tomatik Ltd.» с галочкой и правами владельца. Функция недоступна из приложения.

## Публикация и большие APK
- Публиковать приложения может только компания-владелец «tomatik Ltd.». Проверка в `bs_submit_app` на сервере.
  Чтобы разрешить всем, удалите блок `if not v_is_owner` в `005_external_apk_owner_only.sql` и выполните функцию заново.
- Файлы до 45 МБ грузятся в Supabase Storage (бесплатный лимит 50 МБ). Большие выкладываются в GitHub Releases,
  в форме вставляется прямая ссылка на `.apk`. Подпись, пакет и SHA-256 проверяются при скачивании.

## 2. Сборка APK
Залить проект в GitHub-репозиторий и открыть Actions → Build APK → Run workflow.
APK появится в Artifacts (`BlissStore-apk`). Gradle ставится самим workflow.
Локально: `gradle :app:assembleDebug` (Android Studio / JDK 17).

## 3. Ключи
`gradle.properties`: `SUPABASE_URL`, `SUPABASE_KEY` (anon JWT или `sb_publishable_...`, клиент работает с обоими).
`service_role` в клиент не вставлять никогда.

## 4. Прошивка (привилегированный режим)
Положить APK в `/system/priv-app/BlissStore/`, добавить privapp-permissions для `android.permission.INSTALL_PACKAGES`,
собрать с `PRIVILEGED_INSTALL=true`. На обычном Android флаг ничего не меняет: система показывает свой диалог.

## Структура
- `supabase/migrations`: схема, RLS и RPC, Storage-политики
- `app/.../data`: клиент Supabase (Auth, REST, Storage)
- `app/.../apk`: проверка APK (расширение, MIME, ZIP, манифест, подпись, SHA-256)
- `app/.../download`: WorkManager, пауза/отмена/докачка, уведомления
- `app/.../install`: PackageInstaller Session API
- `app/.../ui`: экраны
