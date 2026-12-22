# Rift

Лёгкий и быстрый VPN/прокси-клиент на базе **sing-box** для **Windows** и **Android** с визуальными группами правил, записью доменов из логов, поддержкой подписок и автообновлением через GitHub Releases.

## Возможности
- **Протоколы**: VLESS (Reality/TLS/WS/gRPC), VMess, Trojan, Shadowsocks, Hysteria2, WireGuard, HTTP/HTTPS, SOCKS5, NaiveProxy (Windows).
- **Маршрутизация**: визуальные группы правил (`# @group`, 100% совместимость с Shadowrocket `.conf`), быстрая запись доменов из логов, выбор приложений (Android Split Tunneling).
- **Подписки**: сворачиваемые списки, переименование, сохранение пользовательских названий серверов при обновлении + сброс к исходному, автообновление по расписанию, TCP-пинг всех серверов без подключения.
- **Дизайн**: светлая и тёмная темы, 3D-глобус Natural Earth 110m с подсветкой страны, 4 стиля иконки (Тёмная, Светлая, Синяя, Металл), виджеты и плитка в шторке Android.
- **Перенос**: полный импорт/экспорт `rift-backup.json` (совместим с `routepanel-backup.json`) между Windows и Android в один клик.
- **Автообновление**: встроенная проверка и установка новых релизов с GitHub Releases.

## Структура
- `windows/` — клиент для Windows (Go + embedded web UI + `sing-box`)
- `android/` — нативный клиент для Android (Kotlin + Jetpack Compose + `VpnService` + `sing-box` + `hev-socks5-tunnel`)

## Скачать
Готовые сборки (`Rift.exe` и `Rift-android.apk`) публикуются в разделе **Releases**.
