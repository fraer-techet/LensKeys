# LensKeys — стеклянная клавиатура

## Сборка с телефона (Termux + GitHub Actions)
1. Создай пустой **приватный** репозиторий на github.com.
2. В Termux:
```
pkg install git gh unzip
termux-setup-storage
cd ~ && unzip ~/storage/downloads/LensKeys.zip
cd LensKeys
git init -b main
git add -A
git commit -m "LensKeys"
gh auth login
git remote add origin https://github.com/ТВОЙ_НИК/LensKeys.git
git push -u origin main
```
3. GitHub → Actions → Build APK → дождись галочки → скачай артефакт `LensKeys-apk`.
4. Распакуй, установи APK, открой LensKeys и пройди шаги 1–3.

Если сборка упала: `gh run view --log-failed` и пришли вывод.

## Жесты
- Пробел влево/вправо — курсор
- Backspace влево — удалять словами
- Долгое на верхнем ряду — цифры; на е/ь — ё/ъ
- Долгое на 🌐 — сменить клавиатуру; на запятой — настройки
- Backspace сразу после автозамены — вернуть своё слово
- «Aя» — ghbdtn → привет
- `12*3=` — результат в подсказках
- Буфер: ★ закрепить, долгое нажатие — удалить

## Словари
Скачиваются при сборке из hermitdave/FrequencyWords (CC BY-SA 4.0): ru, en, uk, de, es, fr.
Для be и kk — импорт своего файла «слово частота» в настройках.
`debug.p12` — личный отладочный ключ, не для публикации в магазине.

## Liquid Glass
Преломление, дисперсия, блики и жидкая капля — AGSL-шейдеры (`Glass.kt`), нужен Android 13+.
Преломляется подложка клавиатуры (встроенная или твоё фото): пиксели чужого приложения за клавиатурой Android клавиатурам не отдаёт.
