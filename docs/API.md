# Сервер и JavaScript-мост 1.3.0

Базовый адрес `https://ozxyr.cc`, пакет `online.n3ryf.antitb`.
В репозитории находится нативный клиент. Для собственного сервера нужен
соответствующий веб-интерфейс и API; URL сервиса не является секретом.

## Вход и устройства

Вход начинается в WebView с кода через бота. `GET /api/me` возвращает пользователя,
CSRF и источник сессии. `POST /api/android/enroll` использует cookie, Origin и CSRF,
привязывает installation_id к аккаунту и выдаёт отдельный токен устройства.
Bearer хранится в Android Keystore, JavaScript его не получает.
`POST /api/android/session` восстанавливает HttpOnly cookie по нативному Bearer.

Основные нативные пути: `/api/android/active`, `/consent`, `/location`, `/logout`
(с общим префиксом `/api/android`), GET `/api/android/events?after=N`.
Обычная геопозиция передаётся с reason=open/interval только при сохранённом согласии.
Устройства и серверные сессии проверяются при каждом защищённом действии.

## Навигатор

Все данные навигатора требуют администратора, включённой беты и уведомлений.
План: GET `/api/admin/navigation/plan?from=<station_id>&to=<station_id>` по cookie.
Приватный UI: `/api/admin/navigation-ui.mjs`; публичного маршрута модуля нет.

Для Android используются POST `/api/android/navigation/start`, `/location`, `/stop`
с Bearer (полный префикс перед каждым действием). Веб-эквиваленты начинаются с
`/api/admin/navigation/` и требуют cookie, Origin и CSRF. Остановить свою поездку
можно также после отключения беты.

Начало принимает `plan_id` из результата планировщика,
`consent_version=navigation-location-v1`, `options` с булевыми ключами
voice/approach/arrival/transfer/boarding/short_names. Выбор ограничен владельцем,
имеет срок и повторно сверяется с расписанием. Ответ содержит session_id, plan,
options. Начатый фоновой сервис получает только этот фиксированный контракт.

Точка: session_id, progress_index, client_key и position с latitude/longitude,
accuracy, timestamp (миллисекунды). История приватная и доступна только администраторам.
Ответ может содержать обновлённый plan при изменении времени; needs_replan и warning
останавливают устаревшие подсказки при отмене или невозможной пересадке.
Остановка принимает session_id. Удаление истории отзывает активные поездки.

## Мост

`window.AndroidApp` доступен только на доверенном HTTPS-адресе. Методы:
getState, onAuthenticated, requestLocation(id), configureLocation, stopLocation,
notificationSettings, copyText, panic, logout, installUpdate, openDownloadPage,
startNavigation(requestJson), stopNavigation, updateNavigationOptions(optionsJson).
getState содержит версию, разрешения, update и navigation; токен не раскрывается.
Для сопровождения требуется navigation_supported=true.
Обратные вызовы включают __antiTBAuthenticated, __antiTBAuthFailed,
__antiTBLocationResult, __antiTBStateChanged, __antiTBFocusStation, __antiTBBack.

## Обновление

GET `/api/app-release` возвращает version, version_code, apk_url, sha256, size,
mandatory_after. Последнее поле оставлено для совместимости; текущая публикация
необязательная. Скачивание и установка — только по нажатию пользователя.
APK URL привязан к origin и имени `/downloads/AntiTB-<version>.apk`.
Размер, хэш, идентификатор пакета, версия и подпись проверяются до установщика.
Понижение версии и смена подписи отклоняются. Android подтверждает установку.
