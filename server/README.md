# Сервер Клинкера

Учебный сервер на Kotlin, Spring Boot и PostgreSQL. Каталог открыт, заказы и доставка требуют сеанса пользователя. На домашнем и тестовом стендах используйте учебные данные. [Инструкция основного Windows-хоста](WINDOWS.md) · [API заказов](API.md) · [API аккаунтов и 2FA](AUTH.md)

## Локальная разработка на Linux

На Ryoku подготовлена база `klinker_dev` на локальном порту PostgreSQL `15434`. В ней три учебных товара и отдельный логин `klinker_dev_app` для API. Если PostgreSQL остановлена, запустите `systemctl --user start klinker-lan-postgresql`. Из папки `server/` запустите локальный API:

```bash
(
  set -a
  source "$HOME/.local/state/klinker-dev/server.env"
  set +a
  bash ./gradlew bootRun --args='--server.port=18082'
)
```

Проверка из другого терминала — `curl -fsS http://127.0.0.1:18082/api/products`. Собирайте Android для эмулятора с `-PcementflowDebugPort=18082`. Для телефона по USB добавьте `-PcementflowUsb=true` и выполните `adb reverse tcp:18082 tcp:18082`. Тесты записи, миграций и удаления выполняйте в отдельной базе разработки.

## База аккаунтов домашнего стенда

Действующая база домашней сборки Android называется `klinker_auth`. Её обслуживает пользовательская служба `klinker-lan-postgresql` на порту `15434`. Системная PostgreSQL на порту `5432` обслуживает прежний стенд без аккаунтов.

Откройте Kitty через меню приложений Ryoku (Super+Space). Для просмотра и обслуживания базы выполните под своей учётной записью на ноутбуке:

```bash
systemctl --user start klinker-lan-postgresql
psql -X -h "$HOME/.local/state/klinker-lan/db/socket" -p 15434 -d klinker_auth
```

В консоли `klinker_auth=>` можно сразу посмотреть число аккаунтов, список и последние заказы:

```sql
SELECT count(*) AS accounts FROM auth_accounts;
SELECT role, count(*) FROM auth_accounts GROUP BY role ORDER BY role;
SELECT id, email, full_name, role, workspace_id, totp_secret IS NOT NULL AS two_factor
FROM auth_accounts ORDER BY id DESC;
SELECT id, product_name, quantity, total, status, owner_account_id
FROM orders ORDER BY id DESC LIMIT 20;
```

Команда `\q` закрывает консоль. Для запуска всего домашнего стенда используйте `systemctl --user start klinker-lan-angie`. Она запустит зависимости API и PostgreSQL. Статус трёх служб смотрите через `systemctl --user status klinker-lan-postgresql klinker-lan-server klinker-lan-angie`.

### Изменить роль

Для штатной смены роли с записью в журнал используйте [административный API](AUTH.md#роли). Для разовой правки с ноутбука введите в `psql` команды ниже, подставив точный email. `EMPLOYEE` выдаёт права сотрудника в текущей рабочей области, `CUSTOMER` возвращает права заказчика. Смена роли отзывает сеансы этого аккаунта. Для входа сотрудника сервер потребует 2FA.

```sql
\set account_email 'test-account@example.test'
\set new_role 'EMPLOYEE'
BEGIN;
WITH updated AS (
    UPDATE auth_accounts
       SET role = :'new_role'
     WHERE email = lower(:'account_email')
       AND role IN ('CUSTOMER', 'EMPLOYEE')
       AND :'new_role' IN ('CUSTOMER', 'EMPLOYEE')
       AND role <> :'new_role'
    RETURNING id, email, role, workspace_id
), revoked AS (
    DELETE FROM auth_sessions
     USING updated
     WHERE auth_sessions.account_id = updated.id
    RETURNING 1
)
SELECT updated.*, (SELECT count(*) FROM revoked) AS sessions_revoked FROM updated;
```

Проверьте строку в результате. Если это нужный аккаунт, введите `COMMIT;`. Чтобы отменить, введите `ROLLBACK;`. Прямая правка через PostgreSQL проходит без записи в журнал приложения. Назначение первого администратора описано в [контракте аккаунтов](AUTH.md#роли).

### Удалить тестовый аккаунт

Укажите точный email тестового заказчика. Запрос удаляет аккаунт без заказов и истории изменения ролей. Сеансы и резервные коды удаляются вместе с аккаунтом. Для аккаунтов с историей в текущей версии отдельной архивации и полной блокировки входа нет.

```sql
\set account_email 'test-account@example.test'
BEGIN;
DELETE FROM auth_accounts AS account
WHERE account.email = lower(:'account_email')
  AND account.role = 'CUSTOMER'
  AND NOT EXISTS (SELECT 1 FROM orders WHERE owner_account_id = account.id)
  AND NOT EXISTS (
      SELECT 1 FROM auth_role_events WHERE account_id = account.id OR actor_id = account.id
  )
RETURNING id, email;
```

После проверки результата введите `COMMIT;` либо отмените через `ROLLBACK;`. При `DELETE 0` аккаунт остался в базе. Список запросов выше покажет его роль и связанные заказы.

## Что понадобится

- JDK 25 для сборки (можно использовать встроенную в Android Studio Java, если установлена версия 25); целевая версия классов JVM — 17. Сборка и локальный запуск с Java из Android Studio проверены.
- Учебная база PostgreSQL и отдельный пользователь с правами на создание таблиц и изменение данных. Установка PostgreSQL — системное действие и требует отдельного согласия.
- Доступ в интернет при первой сборке: Gradle Wrapper загружает Gradle 9.6.0 и проектные зависимости.
- Ключ `CEMENTFLOW_AUTH_KEY` для шифрования секретов TOTP. Сохраните его вне проекта. [Генерация ключа](AUTH.md)

В `build.gradle.kts` указаны версии библиотек. Wrapper запускает нужный Gradle без глобальной установки. Реальные пароли не сохраняйте в файлы проекта и историю Git.

## Подготовка схемы и данных

Для новой учебной базы примените `sql/schema.sql`, `sql/002-accounts.sql` и `sql/demo-data.sql`. Для имеющейся базы начните с резервной копии и примените миграцию аккаунтов. Пример для новой базы с `psql`:

```bash
psql -h 127.0.0.1 -U <имя_пользователя> -d <имя_базы> -v ON_ERROR_STOP=1 -f sql/schema.sql
psql -h 127.0.0.1 -U <имя_пользователя> -d <имя_базы> -v ON_ERROR_STOP=1 -f sql/002-accounts.sql
psql -h 127.0.0.1 -U <имя_пользователя> -d <имя_базы> -v ON_ERROR_STOP=1 -f sql/demo-data.sql
```

Подставьте имена базы и пользователя и при запросе введите пароль интерактивно. Миграция сохраняет существующие заказы. Старые учебные записи остаются доступны сотрудникам рабочей области `demo`.

## Запуск вручную на Linux

Откройте терминал в `server/`, проверьте, что PostgreSQL запущена, и задайте параметры подключения. Для авторизованной версии необходим сохранённый `CEMENTFLOW_AUTH_KEY` из 32 случайных байт в Base64. Создайте ключ один раз, храните вне Git и используйте тот же ключ после перезапусков: без него сервер не расшифрует существующие TOTP-секреты.

```bash
export CEMENTFLOW_DB_URL='jdbc:postgresql://127.0.0.1:5432/<имя_базы>'
export CEMENTFLOW_DB_USER='<пользователь_базы>'
read -rsp 'Пароль PostgreSQL: ' CEMENTFLOW_DB_PASSWORD
printf '\n'
export CEMENTFLOW_DB_PASSWORD
read -rsp 'Сохранённый CEMENTFLOW_AUTH_KEY: ' CEMENTFLOW_AUTH_KEY
printf '\n'
export CEMENTFLOW_AUTH_KEY
bash ./gradlew bootRun --args='--server.port=18081'
```

Команда запускается из папки `server/`. Оставьте терминал открытым; `Ctrl+C` останавливает сервер. В другом терминале проверьте `curl -fsS http://127.0.0.1:18081/api/products`. Это loopback-адрес, доступный только на этом компьютере. Не меняйте привязку на `0.0.0.0` до настройки HTTPS и firewall. USB-сборка Android должна использовать `-PcementflowUsb=true -PcementflowDebugPort=18081`; затем выполните `adb reverse tcp:18081 tcp:18081`.

## Запуск в PowerShell

Для переноса рабочей базы и запуска готового JAR на отдельном ноутбуке используйте [инструкцию основного Windows-хоста](WINDOWS.md). Ниже приведён запуск из исходников для локальной разработки.

Из папки `server` в текущем окне PowerShell задайте адрес базы и учётные данные, подставив локальные значения:

```powershell
$env:CEMENTFLOW_DB_URL = 'jdbc:postgresql://localhost:5432/<имя_базы>'
$env:CEMENTFLOW_DB_USER = '<пользователь_базы>'
$env:CEMENTFLOW_DB_PASSWORD = '<пароль_базы>'
$env:CEMENTFLOW_AUTH_KEY = '<сохранённый_ключ_стенда>'
.\gradlew.bat bootRun
```

Если системный `JAVA_HOME` не настроен, можно указать его только для текущего окна, например `$env:JAVA_HOME = 'C:\Users\Administrator\AppData\Local\Programs\Android Studio\jbr'`. После завершения закройте окно PowerShell: переменные сеанса будут удалены. Серверу нужны работающая база и заполненные переменные окружения.

## Проверки

`.\gradlew.bat test` — модульные тесты правил заказа и доставки; `.\gradlew.bat build` — сборка и тесты. Для проверки полного сценария необходима подготовленная PostgreSQL. Сборка и модульные тесты прошли. API, подключение к PostgreSQL и последовательность статусов проверены; проверочные заказы удалены.

## Старый резервный стенд Windows

С согласия пользователя установлена PostgreSQL 17.12, создана база `cementflow_demo` и отдельная роль `cementflow_app`; схема и демонстрационные товары загружены. Пароли администратора и приложения защищены Windows для текущей учётной записи и находятся вне проекта в `%LOCALAPPDATA%\CementFlow`. Их нельзя перенести на другую учётную запись без перенастройки. Сервер слушает только `127.0.0.1`. Для телефона см. [запуск по USB](../android/README.md).

Чтобы запустить версию с аккаунтами на этом старом стенде, сохраните резервную копию `cementflow_demo` и примените миграцию `sql/002-accounts.sql`. Затем задайте `CEMENTFLOW_AUTH_KEY` в PowerShell и запустите `.\run-local.ps1` из папки `server`. Скрипт берёт пароль базы из хранилища текущего пользователя Windows. Первой сборке нужен доступ Gradle к библиотекам.


