# Основной сервер на Windows

Этот порядок рассчитан на отдельный Windows-ноутбук и новую базу. На нём будут работать API, PostgreSQL и будущая панель управления. Разработка и тестовая база остаются на Linux. [Статус работ и проверок](../HANDOFF.md#план-работы-на-двух-ноутбуках)

## Что перенести

- Скопируйте комплект из `Ventoy/Klinker-Windows` на внутренний диск Windows. Для запуска нужны `klinker-server.jar` и `klinker_auth.dump`. Архив `Klinker-auth-source.zip` содержит исходники и APK домашнего LAN-стенда.
- Для существующей 2FA перенесите прежний `CEMENTFLOW_AUTH_KEY` из `~/.local/state/klinker-lan/server.env` защищённым способом отдельно от дампа. На Windows задайте новые пароли для логинов PostgreSQL.
- Установите [PostgreSQL 18 с pgAdmin и инструментами командной строки](https://www.postgresql.org/download/windows/) и [JDK 25](https://learn.microsoft.com/en-us/java/openjdk/download). Команды ниже предполагают локальный PostgreSQL на порту `5432`. Если установщик выбрал другой порт, подставьте его в `psql`, `pg_restore` и URL JDBC.

## Восстановление базы и первый запуск

В PowerShell из папки с дампом откройте psql под администратором установленной PostgreSQL.

~~~powershell
$pg = 'C:\Program Files\PostgreSQL\18\bin'
& "$pg\psql.exe" -h 127.0.0.1 -p 5432 -U postgres -d postgres
~~~

В psql создайте два логина с отдельными паролями. Владелец обслуживает схему. Логин API работает с прикладными данными.

~~~text
CREATE ROLE klinker_owner LOGIN;
\password klinker_owner
CREATE ROLE klinker_app LOGIN;
\password klinker_app
CREATE DATABASE klinker_auth OWNER klinker_owner;
\q
~~~

Восстановите дамп в пустую базу. При ошибке восстановления остановитесь и проверьте вывод `pg_restore` перед запуском API.

~~~powershell
& "$pg\pg_restore.exe" -h 127.0.0.1 -p 5432 -U klinker_owner -d klinker_auth --exit-on-error --no-owner --no-acl .\klinker_auth.dump
& "$pg\psql.exe" -h 127.0.0.1 -p 5432 -U klinker_owner -d klinker_auth
~~~

В psql выдайте логину API права на таблицы и последовательности.

~~~sql
GRANT USAGE ON SCHEMA public TO klinker_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO klinker_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO klinker_app;
~~~

Выйдите из psql командой `\q`. Запустите JAR из PowerShell. Пароль и ключ вводятся интерактивно.

~~~powershell
$env:CEMENTFLOW_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/klinker_auth'
$env:CEMENTFLOW_DB_USER = 'klinker_app'
$env:CEMENTFLOW_DB_PASSWORD = [System.Net.NetworkCredential]::new(
  '', (Read-Host 'Пароль klinker_app' -AsSecureString)).Password
$env:CEMENTFLOW_AUTH_KEY = [System.Net.NetworkCredential]::new(
  '', (Read-Host 'Сохранённый ключ TOTP' -AsSecureString)).Password
java -jar .\klinker-server.jar --server.port=18081
~~~

Во втором окне PowerShell выполните `Invoke-RestMethod http://127.0.0.1:18081/api/products`. Затем проверьте вход аккаунта с существующей 2FA. После локальной проверки заведите службу Windows для API, например через [WinSW](https://github.com/winsw/winsw), настройте её автозапуск и проверьте запуск после перезагрузки. Пароль БД и ключ TOTP храните в конфигурации с доступом только для учётной записи службы и операторов.

## Публичный HTTPS через Cloudflare

После появления домена создайте Cloudflare Tunnel и запустите `cloudflared` на Windows. В опубликованном маршруте укажите постоянный HTTPS-поддомен, а в поле **Service URL** — `http://127.0.0.1:18081`. PostgreSQL остаётся на `127.0.0.1:5432`. Для подключения телефона используются системное доверие к TLS и авторизация «Клинкера». [Настройка Cloudflare Tunnel](https://developers.cloudflare.com/tunnel/get-started/)

Соберите [APK для HTTPS-домена](../android/README.md#публичный-https). На мобильном интернете без VPN проверьте каталог, вход с TOTP и создание заказа при выключенном Linux. Повторите проверку после смены Wi-Fi на Windows и переподключения туннеля. Для работы основного сервера Windows должен оставаться включённым и подключённым к интернету.

До начала приёма заявок на Windows согласуйте точку перехода с домашнего стенда. Если в Ryoku появились новые записи после выгрузки дампа, сделайте финальную выгрузку после прекращения записи на старом стенде. После перехода источником новых рабочих данных становится Windows.

## Тестирование и обновление копии Linux

- Проверку связи с Windows выполняйте с Linux через `GET /api/products` на опубликованном HTTPS-адресе. Для сценариев с записью, очисткой таблиц и проверкой миграций используйте [локальную базу klinker_dev](README.md#локальная-разработка-на-linux) или отдельный тестовый стенд.
- Для обновления копии настройте на Windows запуск `pg_dump` по расписанию. Храните выгрузку и учётные данные в закрытом каталоге. Передавайте её на Linux через защищённый канал.
- Восстанавливайте выгрузку в отдельную базу на Linux и проверяйте дату и успешность восстановления. Самостоятельные тестовые записи в `klinker_dev` остаются в контуре разработки. [pg_dump](https://www.postgresql.org/docs/18/app-pgdump.html) · [pg_restore](https://www.postgresql.org/docs/18/app-pgrestore.html)

Пример ручной выгрузки из PowerShell. Для задания по расписанию настройте отдельное защищённое хранение пароля и проверку кода завершения `pg_dump` перед передачей файла.

~~~powershell
& "$pg\pg_dump.exe" -h 127.0.0.1 -p 5432 -U klinker_owner -d klinker_auth -Fc --no-acl -f .\klinker_auth.dump
~~~

## Управление сервером и базой

Для просмотра таблиц используйте pgAdmin на Windows. Планируемая панель Compose Desktop будет устанавливаться на тот же ноутбук. Она управляет службой API локально, поэтому может запустить её, когда API остановлен. PostgreSQL остаётся доступной для обслуживания при остановленном API.

В панели нужны профили подключения с адресом и портом, проверка связи, статус и журнал службы, старт и остановка API, просмотр таблиц. Управление статусами заказов, ролями и аудитом использует API приложения. Очистка и удаление таблиц требуют отдельного логина владельца базы и подтверждения. Смену IP самого сетевого адаптера выполняйте в настройках Windows. Мобильное приложение использует адрес Cloudflare.
