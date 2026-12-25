# Russian glossary (AndroidAPS app + AndroidAPSdocs wiki, language ru)

Style: simple, clear, modern standard Russian, short sentences, common words. No slang, no
needless anglicisms where the app already has a Russian word.
Address the user politely with "вы", lowercase ("введите", "ваш телефон"), as the app already does
(67 app strings with вы, 0 with ты; the wiki also uses only вы).
Buttons and menu items: infinitive, as in the approved app strings (Сохранить, Отменить, Удалить,
Начать, Закрыть, Возобновить). Instructions and messages: imperative вы-form (Введите название
задачи., Подтвердите терапию, Повторите попытку.). No "Пожалуйста" (the app drops "Please").
Numbers: decimal comma in prose (34,9 ед.; 5,5 ммоль/л); keep the source format in code, setting
values and formats with placeholders. Percent without a space, as in the app: 10%.
En dash in ranges (1–4 часа). Quotes «…» in prose; keep "…" where the source string already uses
them around a UI label in the app.
Units: insulin ед (app format_insulin_units "%1$.2f ед"; label "Ед" when it stands alone as in
insulin_unit_shortname), ед/ч, г (app shortgram "г"), мг/дл, ммоль/л, мин, ч.
Keep "AAPS" (never "AndroidAPS" unless the source says so).
UI labels: use the app's Russian string in bold, exactly as on screen. Current app strings from
Crowdin are in <WORK>/app_all.json ({key,en,tr}); they are newer than the repo values-ru-rRU files.
About 55% of the app was translated by people before and many strings are approved: existing
approved app strings win over this glossary. If a label looks clearly wrong, use correct Russian
and report it as APP bug.
Names kept in English (Latin letters): Nightscout, Tidepool, xDrip+, BYODA, GitHub, GitHub Actions,
Android Studio, AAPS Builder, Autosens, Autotune, SMB, IOB, COB, ISF, IC, DIA, TDD, UAM, HbA1c,
CGM, Pod, OpenAPS, fork, workflow names, labels of English-only tools (GitHub, Android Studio, pump
displays): English in bold, a short Russian explanation in brackets is fine.
SMS commands, JSON keys, anchors, code, image names, placeholders: unchanged.
Rule: @121563 "PUMP" stays "PUMP" (pump display / SMS word, not translated).

## Terms (app words win; "(app)" = the word the approved app strings use)
loop = цикл; Loop (plugin/label) = Замкнутый цикл (app); closed loop = замкнутый цикл (ЗЦ) (app)
open loop = открытый цикл (app); full closed loop = автономный замкнутый цикл (АЗЦ) (wiki)
hybrid closed loop = гибридный замкнутый цикл
Suspend loop = Приостановить цикл; Resume loop = Возобновить цикл (app)
Running mode = Режим работы (app Compose label; also "Рабочий режим", "Текущий режим" - see report)
Low Glucose Suspend (LGS) = Приостановка на низкой ГК (LGS) (app "Приостановка помпы на низкой ГК")
Objectives = Цели (app); Objective N = Цель N (app); exam = тест (app "Открыть тест")

BG / blood glucose = ГК (глюкоза крови) (app; wiki 160× ГК); not "СК"/"сахар"
BG Source = Источник ГК (app still says "Источник СК" - APP bug)
BG check = Проверка ГК (app); fingerstick = измерение глюкометром
target = цель; BG target = целевое значение ГК / Целевая ГК (app)
temp target (TT) = временная цель (ВЦ) (app; short label "Врем. цель")
Eating soon TT = ВЦ «Ожидаемый прием пищи» (app); Activity = Нагрузка (app); Hypo = Гипо (app)
hypo / hypoglycemia = гипогликемия (short "гипо"); hyper = гипергликемия
carbs = углеводы (app; short "Угли" only where the app uses it); eCarbs = растянутые углеводы (eCarbs) (app)
carb absorption = усвоение углеводов (app); COB = COB (активные углеводы) (app)
insulin = инсулин; IOB = IOB (активный инсулин) (app)
basal = базал (app); basal rate = базальная скорость (app); basal profile = базальный профиль
temp basal / TBR = временный базал (app; short ВБС / "Врем. базал" only as in app labels)
bolus = болюс; extended bolus = пролонгированный болюс (app); super bolus = суперболюс (app)
SMB = SMB (супер микроболюс) (app); UAM = UAM (непредвиденный прием пищи) (app)
ISF = ISF (чувствительность к инсулину); long: Фактор чувствительности к инсулину (ISF) (app)
IC / I:C / carb ratio = IC (углеводный коэффициент) (app)
DIA = DIA (время действия инсулина) (app); peak = пик (app); Load peak from = Загрузить пик из (app)
TDD = TDD (суммарная суточная доза) (app)
Autosens = Autosens (app); Sensitivity detection = Модули чувствительности (app); sensitivity = чувствительность
Dynamic ISF = Динамический ISF (app); Autotune = Autotune (plugin name label "Автонастройка" in app)
profile = профиль; Local profile = Локальный профиль (app); Profile helper = Помощник профиля (app)
profile switch = переключение профиля (app majority; careportal/status labels say "Смена профиля" - quote as on screen)

pump = помпа (app); insulin pump = инсулиновая помпа; virtual pump = виртуальная помпа (app)
patch pump = патч-помпа (app; one string has "Разовая помпа" - APP bug); patch = патч (app)
Pod = Pod (app, Latin, e.g. "Ошибка Pod", "Pod активирован"); pod session = сессия Pod
reservoir = резервуар (app); cannula = катетер (app; "канюля" only where the app has it)
prime / fill = заполнить; Prime/Fill = Прайм/заполнение (app)
site change (pump) = смена места катетера (app "Смена места катетера помпы")
sensor change = замена сенсора; insulin change = замена инсулина; battery change = замена батареи (app)
battery = батарея (app); low battery = низкий заряд батареи (app)
disconnect pump = Отключить помпу (app); reconnect pump = подключить помпу снова / "Возобновить соединение с помпой" (app)
suspend (pump) = приостановить (Omnipod button label "Останов" in app); resume = Возобновить (app)
pair / pairing = выполнить сопряжение / сопряжение (app); unpair = разорвать сопряжение (app combov2)
Bluetooth = Bluetooth
sensor = сенсор (app, wiki 82×; not "датчик" in new text); CGM = CGM (мониторинг глюкозы)
calibration = калибровка (app); smoothing = сглаживание (app)

Settings / Preferences = Настройки (app); plugin preferences = настройки модуля
plugin = модуль (app majority "Модуль включен", "Модули чувствительности"; wiki 17× модуль)
Configuration (v4 menu) = Конфигурация (app); Config Builder (old name) = Конфигуратор (wiki)
Overview (main screen) = главный экран; Actions = Действия (app)
Treatments = Терапия (app); Treatments history = История терапии (app)
Careportal = Портал терапии (app); note = Примечание (app); announcement = Оповещение (app); exercise = Нагрузка (app)
Bolus wizard = Мастер болюса (app); QuickWizard = Мастер быстрых настроек (app + wiki)
Setup Wizard = Мастер установки (app)
Automation = Автоматизация (app); trigger = триггер (app); condition = условие (app); action = действие (app)
scene = сценарий (app label_scene_tile); preset = предустановка (app)
History browser = Просмотр журнала (app; one other "История"); Statistics = Статистика (app)
Maintenance = Обслуживание (app); log files = файлы журналов (app)
Export settings = Экспорт настроек (app); Import settings = Импортировать настройки (app)
Unattended settings export = Автоматический экспорт настроек (app)
master password = Главный пароль (app; one "мастер-пароль" - APP inconsistency)
master (Master/Client control) = основной телефон / основное устройство; client = клиент
remote control = удаленное управление (app majority "Удаленная команда", "Удаленный болюс")
remote monitoring = удаленный мониторинг; follower = фолловер (app; wiki spells фоллоуэр/фолоуер - unify to фолловер)
caregiver = опекун / родители; clinician = врач
Nightscout client / NSClient = клиент NS (app); sync = синхронизация (app); full sync = полная синхронизация (app)
upload (to NS) = загрузить (app majority; uploader = загрузчик (app)); download (a file) = скачать
alarm = сигнал тревоги; alert = оповещение (app); notification = уведомление (app)
snooze = отложить (app "Отложить оповещения AAPS")
watch / smartwatch = смарт-часы (app "Смарт-часы Wear"); watchface = циферблат (app); complication = дополнение (app)
Engineering mode = Режим отладки (app); Simple mode = Простой режим (app)
build (verb) = собрать; build (noun) = сборка; keystore = хранилище ключей (wiki); keystore file = файл хранилища ключей (.jks)
OK = OK; Cancel = Отменить (app); Save = Сохранить; Delete / Remove = Удалить; Edit = Редактировать (app)

## Links to other wiki pages
Link text that names another page must use that page's Russian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## App labels fixed on Crowdin (local values-ru-rRU files are older; these win)
(see app_all.json)

## User decisions
- Wiki: upload only (CROWDIN_NO_APPROVE=1); the user approves. App: translate missing strings + fix clear errors (app_fix.js approves).
- Where the app and the wiki disagree, the app wins.

## Added 2026-11-28 (Omnipod 5, AP550)
personal certificate = личный сертификат; GitHub account = учетная запись GitHub; verified e-mail address = подтвержденный адрес электронной почты
two-factor authentication = двухфакторная аутентификация; engineering mode builds = сборки с режимом отладки
Pod Error = Ошибка Pod (app); Pod History = Журнал Pod (app); Pump History = Журнал помпы (app); Over %1$s left = Осталось более %1$s (app)
Uncertain commands = Неподтвержденные команды; Pod faults = Сбои Pod
infusion set = инфузионный набор; pair wizard = мастер сопряжения; prompt (pump screen) = подсказка; Pair (button) = Выполнить сопряжение (app)
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- Omnipod 5: Import certificate = Импорт сертификата; Error importing certificate = Ошибка импорта сертификата; Unable to connect. = Не удалось подключиться.
- Omnipod 5 alarms: Blockage detected = Обнаружена закупорка (= app occluded header); Pod Out of Insulin = В Pod закончился инсулин; Pod Shut-Off = Pod отключился; Check your BG. = Проверьте ГК.
- Omnipod 5: SMB "unable to verify" message follows the app string smb_delivery_status_uncertain
- AP550: Insulin pump not bound = Инсулиновая помпа не привязана; Scan = Сканировать; QR code scan = Сканировать QR-код; Connect Status = Статус подключения
- AP550: Stop / Resume pump Injection = Остановить / Возобновить подачу инсулина; Turn pump sound on/off = Включить/выключить звук помпы; Visualize basal as percentage = Показывать базал в процентах
- AP550: Hypoglycemia risk alert = Оповещение о риске гипогликемии; 4-hour / Daily total bolus limit = Лимит суммы болюсов за 4 часа / Суточный лимит суммы болюсов; AAPS blood glucose data lost = AAPS: данные глюкозы крови потеряны
- AP550: Communication error, please reconnect the pump = Ошибка связи, подключите помпу снова

To check:
- (no conflicts with the glossary found)

## Added 2026-11-29
- device discard = Утилизировать (one word for all buttons that throw away a used patch or pod, as discard_device): Утилизировать, Утилизировать патч, Утилизировать Pod. Texts that quote the button say «Утилизировать». Was "Завершить пользование" for EOPatch and Omnipod. Discarding unsaved changes (discard) stays Сбросить.
- Using M8 with Ottai app (heading) = Использование M8 с приложением Ottai

## Added 2026-12-25

- Resistant +x% (chip) = Резистентен +%1$d%%
- Sensitive −x% (chip) = Чувствителен −%1$d%%
- Ends (scene) = Завершится
- Ongoing (one-off scene, always has an end) = Разовый
- slow absorption = медленное усвоение
- Liquor = Крепкий алкоголь
- Load target from = Загрузить цель из
- Status lights settings = Настройки индикаторов состояния
- Compatible phones (wiki page title) = Совместимые телефоны
- Food is shared through Nightscout (wiki heading) = Продукты синхронизируются через Nightscout
- Overview watchface = Циферблат «Главный экран»
- Glucose circle (watch) = Круг ГК
- Insulin now (watch) = Инсулин сейчас
- %1$s copy %2$d = Копия %2$d %1$s
