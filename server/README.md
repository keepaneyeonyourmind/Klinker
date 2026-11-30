# Сервер Клинкера

Kotlin, Spring Boot и PostgreSQL. Ветка `main` содержит базовый API без авторизации. Аккаунты, TOTP и роли разрабатываются в рабочей копии `~/Projects/Klinker-auth`; её контракты находятся в `~/Projects/Klinker-auth/server/AUTH.md` и `~/Projects/Klinker-auth/server/API.md`.

## Запуск установленного сервера на Ryoku

Постоянный стенд использует `postgresql.service`, `klinker.service`, базу `cementflow_demo` и порт `8080`. Запуск и проверка:

```bash
sudo systemctl start postgresql.service klinker.service
systemctl --no-pager --full status postgresql.service klinker.service
pg_isready -h 127.0.0.1 -p 5432
curl -fsS http://127.0.0.1:8080/api/products
```

Остановка приложения: `sudo systemctl stop klinker.service`. Просмотр журнала: `journalctl -u klinker.service -n 100 --no-pager`. Закрытая конфигурация лежит в `/etc/klinker/server.env`. Не копируйте её в репозиторий.

Эта служба пока запускает исходную версию API без аккаунтов. Не заменяйте `/opt/klinker/server.jar`, пока не сделаны резервная копия базы, миграция схемы, настройка ключа шифрования и проверка отката.

## Сборка базовой версии на Linux

Из `server/` установите Java 25 в `JAVA_HOME`, заполните значения базы и запускайте сервер в текущем терминале:

```bash
export CEMENTFLOW_DB_URL='jdbc:postgresql://127.0.0.1:5432/cementflow_demo'
export CEMENTFLOW_DB_USER='cementflow_app'
read -rsp 'Пароль PostgreSQL: ' CEMENTFLOW_DB_PASSWORD
printf '\n'
export CEMENTFLOW_DB_PASSWORD
bash ./gradlew bootRun
```

Секрет вводится скрыто и остаётся только в окружении текущего терминала. Завершите сервер сочетанием `Ctrl+C`.

## Windows

Для базовой версии в PowerShell с настроенной локальной PostgreSQL запустите `.\run-local.ps1` из `server/`. Для версии с аккаунтами на отдельном ноутбуке используйте `НАСТРОЙКА-WINDOWS.txt` из комплекта переноса. [Инструкция развёртывания klinker-auth](https://github.com/keepaneyeonyourmind/Klinker/blob/klinker-auth/server/WINDOWS.md)

## Схема и учебные данные

Для базы базовой версии применяются `sql/schema.sql` и `sql/demo-data.sql`. Для авторизованной версии используйте отдельную базу и порядок из `~/Projects/Klinker-auth/server/AUTH.md`. Перед миграцией существующей базы сделайте резервную копию.
