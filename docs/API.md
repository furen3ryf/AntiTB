# Сервер и JavaScript-мост

Базовый URL задаётся в `Api.BASE`: `https://zcp.n3ryf.online`. Android-клиент использует ту же карту, что сайт. URL приложения не является секретом; секретные токены в исходниках отсутствуют. Для собственного сервера потребуется соответствующий веб-интерфейс и реализация API.

## Вход и устройство

1. В WebView пользователь подтверждает одноразовый код через Telegram-бота. Сайт сохраняет Secure/HttpOnly cookie сессии.
2. `GET /api/me` возвращает пользователя, CSRF и источник сессии.
3. `POST /api/android/enroll` с cookie, Origin и CSRF регистрирует `installation_id` и версию, возвращает отдельный токен устройства. Сервер привязывает cookie-сессию к установке.
4. Нативный токен используется как Bearer, хранится в Android Keystore в зашифрованном виде.

## Нативные методы API

| Метод | Путь | Назначение |
|---|---|---|
| POST | `/api/android/active` | Открытие приложения, учёт использования, состояние согласия |
| POST | `/api/android/consent` | `enabled` и `consent_version=android-location-v1` |
| POST | `/api/android/location` | Свежая позиция, `request_key`, причина `open` или `interval` |
| GET | `/api/android/events?after=N` | Новые рассылки с курсором |
| POST | `/api/android/logout` | Отзыв устройства и связанных сессий |

Позиция содержит `latitude`, `longitude`, `accuracy`, `timestamp` (миллисекунды), уникальный `client_key`. Публикацию делает веб-интерфейс через `/api/reports` с cookie, CSRF, категориями, ключом идемпотентности и полученной нативной позицией. Сервер проверяет расстояние до станции, точность, время, блокировки и согласие. Администраторы могут отправлять замечания без GPS.

## JavaScript-мост

WebView предоставляет объект `window.AndroidApp`. Действия разрешены только при открытом доверенном HTTPS-адресе карты. Внешние ссылки открываются через Android. Нативный токен не передаётся JavaScript-коду.

Методы: `getState`, `onAuthenticated`, `requestLocation(id)`, `configureLocation`, `stopLocation`, `notificationSettings`, `copyText`, `panic`, `logout`.

Обратные вызовы карты: `__antiTBAuthenticated`, `__antiTBAuthFailed`, `__antiTBLocationResult(id,position,error)`, `__antiTBStateChanged`, `__antiTBFocusStation`, `__antiTBBack`.

Отзыв согласия и удаление истории проверяются сервером; клиентское разрешение Android само по себе не заменяет серверное согласие.
