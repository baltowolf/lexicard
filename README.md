# Lexicard

Веб-сервис для запоминания английских слов, фразовых глаголов и словосочетаний (для одного пользователя) с агрегацией открытых словарей и простым интервальным повторением.

## Стек

- Java 17, Gradle Wrapper (`./gradlew` / `gradlew.bat`)
- Spring Boot 3 (Web, Data JPA, Validation, Flyway)
- PostgreSQL 16 (`compose.yaml` или внешний инстанс)
- Jsoup + `java.net.http.HttpClient` (Cambridge Dictionary, Oxford Learner's Dictionaries, Free Dictionary API, Wiktionary, Datamuse)
- Адаптивный статический интерфейс (desktop + mobile)

## Возможности

- **Нормализация**: приведение добавленного слова к начальной форме / инфинитиву (`went` → `go`, `reasons` → `reason`, `gave up` → `give up`).
- **Агрегация словарей**: поиск определений, транскрипций (UK/US IPA), аудио, уровней CEFR, коллокаций, синонимов и идиом; ранжирование по важности/популярности и сохранение с примерами употребления.
- **Фразы и подсказки**: при добавлении словосочетания сначала ищется точное совпадение целиком; если не найдено — предлагаются максимально похожие варианты.
- **Word Family**: автоматический подбор связанных слов других частей речи от того же корня (`reason` → `reasonable`, `reasonably`, `unreasonable` и др.) с кратким описанием и быстрым созданием карточки.
- **Повторение**: поочерёдный показ полных карточек с 3 оценками (`Вообще забыл`, `Так себе`, `Хорошо`) — плохо заученные слова появляются чаще.

## Запуск

1. Запустите PostgreSQL (например, через Docker):
   ```bash
   docker compose up -d
   ```
   По умолчанию ожидается БД `lexicard` на `localhost:5432` (`postgres` / `postgres`). Параметры можно переопределить переменными окружения `DB_URL`, `DB_USER`, `DB_PASS`, `PORT`.

2. Запустите приложение из терминала или IntelliJ IDEA (Gradle task `bootRun` / класс `com.lexicard.LexicardApplication`):
   ```bash
   ./gradlew bootRun
   ```

3. Откройте `http://localhost:8080`.

## Тесты

```bash
./gradlew test
```
