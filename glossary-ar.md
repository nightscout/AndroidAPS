# Arabic glossary (AndroidAPS app + AndroidAPSdocs wiki, language ar)

Built 2026-11-28 from the ar app strings on Crowdin (<WORK>/app_all.json: 5136 strings, about 99%
translated, but NONE approved). Nothing in the app has been checked by a proofreader, so the words
below are the most common correct choice, not an approved one. Never copy an app string without
checking it against its own English: in a sample of 100 strings about 5 were clearly wrong and 4
more doubtful (wrong meaning, a word dropped, a folder name translated).

**Marker:** `(chosen)` after a term means "chosen 2026-11-28, best effort": the app had no word, two
or more words, or a wrong word, and the choice was made without a native proofreader. Such terms can
be changed later; change them here first and then fix the app strings that use the old word.

## Style

- Modern Standard Arabic (الفصحى المعاصرة), simple and clear, short sentences, common words. No
  dialect words. Medical words as used in Arabic diabetes care (سكر الدم، الأنسولين، الكربوهيدرات).
- Address: the app uses the masculine singular imperative ("قم بـ…", "أدخل", "اختر", "انقر") and
  the impersonal "يرجى …" (104 strings; "الرجاء" 8, "من فضلك" 1). Keep both, as the app does: "يرجى +
  verbal noun" for requests and warnings ("يرجى تحديث حالة المضخة اللاصقة"), the short imperative
  for steps ("انقر فوق 'التالي'"). Possessive "ـك" (يمكنك، إعداداتك) is fine. No plural "ـكم"
  forms. (chosen: keep the app's form, Arabic Android uses the same.)
- Buttons, menu items, switches: verbal noun (مصدر), as the app does: حفظ، إلغاء، تأكيد، تفعيل،
  تعطيل، حذف، إضافة، تعديل، إعادة المحاولة. Not the imperative ("احفظ").
- Status words: adjective or past participle: مفعّل / معطّل، متصل / غير متصل، معلّق.
- No tashkeel (vowel marks). The app has 557 strings with marks ("المِلَفّ"، "قَبُول"، "خِيار"،
  "سكر الدَّم") next to the same words without them; write "الملف"، "قبول"، "خيار"، "سكر الدم". A
  shadda is allowed only where a word is ambiguous without it (مفعّل). (chosen)
- Hamza: "اقتران" (not "إقتران", 21 strings), "الانخفاض" (not "الإنخفاض"), "الأنسولين" (not
  "انسولين"), "إعادة"، "إلغاء".
- Numbers: Western digits 0-9, as the app does (509 strings with digits, only 1 with Arabic-Indic
  digits). Decimal point "." (1.5 ساعة، 0.05 وحدة/ساعة). Never change digits inside a placeholder or a
  value.
- Percent: "%" (in format strings "%%", exactly as the English). Not "٪" (24 strings use it; in a
  formatted string a changed "%%" can crash the app). (chosen)
- Punctuation: Arabic comma "،" and question mark "؟" after Arabic text, as the app does (367 / 101
  strings). Full stop ".". Quotes: straight "…" and '…' as the app does.
- Units (app format strings win; check `units_*`, `format_*` in app_all.json):
  insulin U = وحدة (app units_short, insulin_unit_short); U/h = وحدة/ساعة; very short (graph
  placeholders like `--U`) = و and و/س (app no_iob_u, no_tmp_basal_u_h);
  mg/dL = ملليغرام/ديسيلتر (app units_mgdl); mmol/L = مليمول/لتر (app units_mmol); mmol/mol = مليمول/مول;
  g = غ (short, app shortgram), غرام in sentences; min = دقيقة; h = ساعة, short س (app hour_short);
  s = ثانية. Value before unit: "%1$.2f وحدة", "%1$d دقيقة". Do not mix "ملجم/ديسيلتر" or Latin
  "mg/dL" into Arabic text, except where the English sentence names both units for the reader.
- Right-to-left: write natural Arabic; never reorder, reverse or translate placeholders (%1$s, %2$d,
  %%), tags, links, `\n`, Latin names, numbers, SMS commands or Markdown. They stay exactly as in the
  English. A Latin word at the start or end of a sentence is fine; do not add direction marks.
  A slash between Arabic units stays "/" (not "\": app wizard_result_ecarbs has "\" - bug).
- UI paths in the wiki: arrow ← (الإعدادات ← المضخة), as in the Hebrew glossary; keep `&#062;`
  entities unchanged. "Left/right of a control": write "بجانب" (the layout is mirrored); keep
  left/right only when describing a screenshot.
- Stay in Latin letters: AAPS (never "AndroidAPS" unless the source says so), AAPSClient,
  Nightscout, NS, Tidepool, xDrip+, Dexcom, Libre, Medtronic, Omnipod, Dana, Combo, Insight, Equil,
  EOPatch, Medtrum, Diaconn, CareLevo, RileyLink/OrangeLink, Garmin, Wear OS, GitHub, Android Studio,
  AAPS Builder, Google Drive, Bluetooth names of devices, firmware codes (E13, M26), HTTP, PIN, OTP,
  and the abbreviations SMB, UAM, AMA, IOB, COB, TBR, ISF, IC, DIA, TDD, CGM, LGS, BGI, HbA1c, APS,
  DST.
- Abbreviations: the app writes the Arabic term followed by the Latin abbreviation ("الأنسولين النشط
  IOB"، "الجرعات التصحيحية الصغيرة SMB"). In running text use "Arabic term (ABBR)" at first use,
  then the Arabic term or the abbreviation. In short labels use the app label as it is.
- UI labels: quote the app's Arabic string in bold, exactly as on screen. If the app label is
  clearly wrong, use correct Arabic and report it as APP bug (`APP <file> <key> | now | should`).
  Labels of English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays) stay
  English in bold; a short Arabic explanation in brackets is fine.
- SMS commands, JSON keys, anchors, code, file and folder names ("preferences" folder), image names:
  unchanged.

## Loop and algorithm
loop = الحلقة (app 77; status_loop, configbuilder_loop)
closed loop = الحلقة المغلقة (app loop_status_closed "حلقة مغلقة")
open loop = الحلقة المفتوحة (app loop_status_open)
Low Glucose Suspend (LGS) = إيقاف الضخ عند انخفاض السكر (LGS) (chosen; app has 4 forms, see below)
running mode = وضع التشغيل (app label_running_mode_title)
Suspend loop = تعليق الحلقة (app title_activity_suspend_loop); Resume loop = استئناف الحلقة (app)
suspended = معلّق (app); suspend (pump delivery) = تعليق ضخ الأنسولين (app)
resume delivery = استئناف الضخ (app; not "استئناف التوصيل" as in Equil)
Disconnect pump = فصل المضخة (app); Reconnect pump = إعادة توصيل المضخة (app)
simple mode = الوضع المبسط (app); hardened mode = وضع الحماية المشددة (app)
algorithm = الخوارزمية (app)
SMB = الجرعة التصحيحية الصغيرة (SMB); plural الجرعات التصحيحية الصغيرة (app 53)
UAM = الوجبات غير المعلنة (UAM) (chosen)
AMA = المساعدة المتقدمة للوجبات (AMA) (app "نظام المساعدة المتقدم للوجبات AMA")
Autosens = Autosens (الحساسية التلقائية) (chosen; app has "الحساسية التلقائية" 6, "الآلية" 3)
Autotune = Autotune; plugin label = الضبط الآلي (app autotune)
sensitivity = الحساسية (app); insulin sensitivity = حساسية الأنسولين (app)
Dynamic ISF = معامل الحساسية الديناميكي (Dynamic ISF) (chosen)
deviation = الانحراف (app "الانحرافات")
prediction = التنبؤ (app); prediction lines = خطوط التنبؤ (chosen)
eventual BG = سكر الدم المتوقع (chosen)
constraint = قيد / القيود (app)
max IOB = الحد الأقصى للأنسولين النشط (max IOB) (app 6; not "الموجود في الجسم")
max basal = الحد الأقصى للأنسولين القاعدي (app)
plugin = الإضافة (app)
request (loop) = طلب (app)
delta = التغير (Delta) (app delta "التغيير", cwf "التغير"; chosen: التغير)
avg delta = متوسط التغير (app)
BGI = تأثير سكر الدم (BGI) (chosen; app bgi_shortname is a long sentence for a short label - bug)

## Glucose, carbs, insulin
BG / blood glucose = سكر الدم (app bg_label, 111; "غلوكوز الدم" 40 in long texts)
glucose = الغلوكوز (app; never "الجلوكوز")
BG value / BG reading = قراءة سكر الدم (app)
target = الهدف (app target_label); BG target = هدف سكر الدم
high / low = مرتفع / منخفض (app)
in range = ضمن النطاق; Time in Range = الوقت في النطاق المستهدف (app tir)
hypo = انخفاض السكر (app hypo "انخفاض", cgp_hypo "هبوط السكر"; chosen: انخفاض السكر in prose)
hyper = ارتفاع السكر (app cgp_hyper)
carbs = الكربوهيدرات (app 82; labels "كربوهيدرات")
eCarbs / extended carbs = الكربوهيدرات الممتدة (app menu_ecarb)
COB = الكربوهيدرات المتبقية (COB) (app 22; cob "الكربوهيدرات النشط" is wrong grammar - bug)
IOB = الأنسولين النشط (IOB) (app 33; iob label "أنسولين نشط")
Basal IOB / Bolus IOB = الأنسولين النشط القاعدي / الأنسولين النشط من الجرعات (chosen)
meal = الوجبة (app)
absorption = الامتصاص; carb absorption = امتصاص الكربوهيدرات (app)
insulin = الأنسولين (app 541)
ISF = معامل حساسية الأنسولين (ISF) (app isf_short; label isf_label "معامل الحساسية")
IC / I:C = نسبة الأنسولين إلى الكربوهيدرات (IC); short label معامل الكربوهيدرات (app ic_label) (chosen, see inconsistencies)
DIA = مدة عمل الأنسولين (DIA) (app dia_label)
peak (insulin curve) = الذروة; Peak Time = وقت الذروة (app)
TDD = إجمالي الجرعة اليومية (TDD) (app status_tdd)
insulin concentration = تركيز الأنسولين (app)
insulin configuration = إعدادات الأنسولين (app manage_insulin_desc)
pen (insulin pen) = قلم الأنسولين (app "قلم")
units (insulin) = الوحدات (app); see Style for unit symbols
calibration = المعايرة (app)
smoothing = تنعيم البيانات / التنعيم (app)
sensor = المستشعر (app 28; "الحساس" 6 - chosen: المستشعر)
CGM = المراقبة المستمرة للغلوكوز (CGM) (app); CGM device = جهاز المراقبة المستمرة للغلوكوز
Sensor Start / Sensor Insert / Sensor change = بدء المستشعر / تركيب المستشعر / تغيير المستشعر (app)
warm-up (sensor) = الإحماء (app)
trend arrow = سهم الاتجاه (chosen); trend = الاتجاه (app)
missed readings = القراءات المفقودة (chosen)

## Bolus, basal, targets, profile
bolus = جرعة (labels, app bolus) / جرعة الأنسولين (prose) (chosen, see inconsistencies: never
  "جرعة أنسولين الوجبات" for a generic bolus)
meal bolus = جرعة الوجبة (app "جرعة الوجبة")
correction bolus = جرعة تصحيحية (chosen)
extended bolus = الجرعة الممتدة (app 24)
superbolus = الجرعة الفائقة (Superbolus) (app loop_status_superbolus "جرعة فائقة")
deliver (insulin) = ضخ / إعطاء (app "ضخ الجرعة", "إعطاء جرعة")
delivery = ضخ الأنسولين (app 61)
basal = الأنسولين القاعدي (app 131; not "الأساسي")
basal rate = معدل الأنسولين القاعدي (app basal_long_label)
temp basal / TBR = المعدل القاعدي المؤقت (TBR) (app temp_basal; long: معدل الأنسولين القاعدي المؤقت)
zero temp basal = معدل قاعدي مؤقت صفري (chosen)
temp target / TT = الهدف المؤقت (app 44)
Eating soon / Activity / Hypo (TT presets) = قبل الأكل / نشاط / انخفاض السكر (chosen for Eating soon;
  app eatingsoon "الأكل قريبًا" is literal; Activity, Hypo = app)
preset = إعداد مسبق (app "الإعدادات المسبقة")
profile = الملف الشخصي (app 92; never the tashkeel form "المِلَفّ")
profile switch = تبديل الملف الشخصي (app careportal_profileswitch; never "مفاتيح")
Activate profile = تفعيل الملف الشخصي (app)
percentage = النسبة المئوية (app)
time shift = إزاحة الوقت (app timeshift_label; "تحويل الوقت" 4 in other strings - chosen: إزاحة الوقت)
local profile = الملف الشخصي المحلي (chosen); Profile helper = مساعد الملف الشخصي (app "مساعد المِلَفّ")
default profile = الملف الشخصي الافتراضي
Calculator (menu, wizard) = الحاسبة (app menu_wizard "آلة حاسبة"; chosen: الحاسبة)
bolus wizard / bolus calculator = حاسبة الجرعة (app uel_bolus_calculator) (chosen over "معالج الجرعات")
QuickWizard = المعالج السريع (QuickWizard) (app quickwizard_managemnt)
setup wizard = معالج الإعداد (app)

## Pump and devices
pump = المضخة (app)
pump driver = برنامج تشغيل المضخة (app; not "مشغل المضخة")
virtual pump = مضخة افتراضية (app)
pod (Omnipod) = المضخة اللاصقة (app 95; "البود" once in omnipod_common_..._start_pod_activation_title - bug)
patch (EOPatch, CareLevo) / patch pump = المضخة اللاصقة (app)
reservoir = الخزان (app 34)
cartridge = الخرطوشة (app "خرطوشة"; where the pump calls the reservoir a cartridge)
cannula = القنية (app)
infusion set = مجموعة التسريب (chosen; app has "مجموعة الضخ", "مجموعة الحقن")
tube / tubing = الأنبوب (app)
prime = تجهيز (app step_prime); Prime/Fill = تجهيز/تعبئة (chosen; app menu_prime_fill "تمهيد/ملء")
fill (reservoir, pod) = تعبئة (app 10; "ملء" 6)
needle = الإبرة; applicator = أداة التركيب (chosen; app "أداة التطبيق")
site change (careportal, cannula) = تغيير موضع القنية (chosen; app "تغيير القنية", "تغيير الموقع")
Pump Site Change = تغيير موضع تركيب المضخة (app careportal_pump_site_change, shortened)
site rotation = تدوير مواضع التركيب (app)
battery = البطارية (app); battery change = تغيير البطارية (app); low battery = البطارية منخفضة (app)
occlusion = انسداد (app)
pair / pairing = الاقتران (noun, app 44); Pair <device> = إقران <device> (app rileylink_pair)
unpair = إلغاء الاقتران (app unpair)
paired = مقترن (app)
connect / disconnect = الاتصال / قطع الاتصال (Bluetooth link, app); disconnect the pump from the
  body = فصل المضخة (app)
connected / disconnected = متصل / غير متصل (app)
Bluetooth = البلوتوث (app 28)
scan = البحث (chosen)
firmware = البرنامج الثابت (app)
serial number = الرقم التسلسلي
history = السجل (app); pump history = سجل المضخة (app)
event = الحدث (app); event type = نوع الحدث (app)
alarm = إنذار (app alarm)
alert = تنبيه (app)
warning = تحذير (app)
notification = إشعار (app; notification "إشعارات" is plural - bug)
snooze = غفوة (app)
silence / mute = كتم (chosen; app "صامت" = silent is an adjective, not an action)
Mute for %1$d min = كتم لمدة %1$d دقيقة (chosen; app "إسكات")
activate / deactivate (pod, patch) = تفعيل / إلغاء تفعيل (app)
discard (patch, pod) = التخلص من (app)
expire / grace period = انتهاء الصلاحية / فترة السماح (app)

## Screens, menus, actions
Overview (main screen) = نظرة عامة (chosen; no app string)
Home (main screen) = الرئيسية (chosen); but the scene icon label home_icon_label (a place, next to
  Work / School / Hotel) = المنزل, which is correct there (2026-11-28)
Treatments = العلاجات (app); Treatment (menu) = العلاج (app)
Careportal = بوابة الرعاية (app)
Objectives = الأهداف (app objectives; see inconsistencies)
Objective N = الهدف N (prose: always with the number)
Automation = الأتمتة (app 8; not "الوضع التلقائي")
trigger = المشغّل (app "مشغل")
condition = الشرط (chosen)
action = الإجراء (app)
scene = المشهد (app)
Configuration = التهيئة (chosen; app nav_configuration "الإعدادات" clashes with Settings)
Config Builder (old name) = التهيئة
Settings / Preferences = الإعدادات (app menu_settings; "التفضيلات" only for search_category_preferences)
Maintenance = الصيانة (app)
History browser = متصفح السجل (app)
Statistics = الإحصائيات (app statistics; "الإحصاءات" in one place)
note = ملاحظة (app); question = سؤال; announcement = إعلان; exercise = رياضة (app)
Export / Import settings = تصدير الإعدادات / استيراد الإعدادات (app)
Reset databases = إعادة تعيين قواعد البيانات (app)
user entries = إدخالات المستخدم (app "مدخلات المستخدم")
log / logs = السجل / السجلات (app); Delete logs = حذف السجلات (app)
master password = كلمة المرور الرئيسية (app)
password = كلمة المرور; PIN = رمز PIN (app "رمز الدخول PIN")
Cancel = إلغاء (app); OK = موافق (app ok; "تم" only where the English means "done")
Save = حفظ; Close = إغلاق; Next = التالي; Back = رجوع (app)
Confirm = تأكيد; Refresh = تحديث; Retry = إعادة المحاولة (app)
Stop = إيقاف; Exit = خروج; Default = افتراضي; None = بدون (app)
Enable / Disable = تفعيل / تعطيل (app); enabled / disabled = مفعّل / معطّل (app)
Yes / No = نعم / لا; Delete = حذف; Edit = تعديل; Add = إضافة (app)
Select = اختر (app)
duration = المدة (app)
error = خطأ; info = معلومات (app)

## Sync, remote, watch
Nightscout = Nightscout; NS = NS
API secret = المفتاح السري لواجهة API (app "المفتاح السري لواجهة")
sync = المزامنة (app)
upload = رفع (app 14; not "تحميل", which reads as download)
download = تنزيل (app)
uploader = جهاز الرفع (app)
cloud = السحابة (app)
master (device) = الجهاز الرئيسي (app 35); master phone = الهاتف الرئيسي (app)
client = الجهاز العميل / العميل (app); client control = التحكم من العميل (app)
AAPSClient = AAPSClient
Caregiver (client role) = مقدم الرعاية (app)
follower = المتابع (chosen)
remote control = التحكم عن بعد (app)
remote command = أمر عن بعد (app)
signed command = أمر موقّع (app)
SMS = رسالة قصيرة (SMS) (app); SMS commands = أوامر الرسائل القصيرة (SMS); command words stay English
token = الرمز المميز (token) (chosen)
phone = الهاتف (app)
smartwatch / watch = الساعة الذكية / الساعة (app)
watchface = واجهة الساعة (app)
complication (watch) = عنصر واجهة الساعة (Complication) (chosen; app "التعقيد" / "المضاعفة" are wrong:
  they mean a difficulty / a medical complication)
tile (Wear OS) = البطاقة (app)
heart rate = معدل ضربات القلب (chosen); steps = الخطوات (app)

## Links to other wiki pages
Link text that names another page must use that page's Arabic title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## App inconsistencies (2026-11-28) and the choice made
- **Bolus:** "جرعة أنسولين الوجبات" ("meal insulin dose", 95 strings + 12 plural) is used for every
  bolus, also automated boluses and SMB context ("disable vibrations on automated bolus" became
  "automated meal insulin dose"; Omnipod "Set Bolus" = "تعيين أنسولين الوجبات"). Other forms: "جرعة"
  (app bolus), "الضخ" (menu_bolus), "البلّوسية". A bolus is not always for a meal; this is a meaning
  error. Choice: جرعة / جرعة الأنسولين; "جرعة الوجبة" only for a meal bolus. (chosen) - largest fix
  in the app, ~100 strings.
- **Basal:** "القاعدي" (179) vs "الأساسي/الأساس" (26: complication_br "المعدل الأساسي",
  scene texts "الضخ الأساسي"). Choice: القاعدي.
- **Temp basal:** "المعدل القاعدي المؤقت" (labels) vs "معدل الأنسولين القاعدي المؤقت" (long) vs "الضخ
  المؤقت" (uel_accepts_temp_basal) vs "الأنسولين القاعدي المؤقت". Choice: المعدل القاعدي المؤقت; the
  long form is fine in sentences. equil_record_basal_temp drops "temporary" - bug.
- **Profile:** "الملف الشخصي" (92) vs "المِلَفّ الشخصي" with marks (39) vs "ملف" alone. Choice: الملف
  الشخصي, no marks.
- **Profile switch:** "تبديل الملف الشخصي" (17) vs "مفاتيح الملف الشخصي" (migrating_profile_switches:
  "keys/switches", wrong) vs "تغيير الملف الشخصي". Choice: تبديل الملف الشخصي.
- **Sensor:** "المستشعر" (28) vs "الحساس" (6, sensor_label). Choice: المستشعر.
- **BG:** "سكر الدم" (111) vs "غلوكوز الدم" (40) vs "مستوى السكر بالدم". Choice: سكر الدم; الغلوكوز
  for "glucose".
- **IOB:** "الأنسولين النشط" (33) vs "الأنسولين الموجود في الجسم" (7). Choice: الأنسولين النشط.
- **COB:** "الكربوهيدرات المتبقية" (22) vs "الكربوهيدرات النشط" (cob label, wrong agreement). Choice:
  الكربوهيدرات المتبقية.
- **SMB:** long "الجرعات التصحيحية الصغيرة" also in the short labels smb_shortname and
  loop_status_smb_text, which are meant to be short. Choice: keep the term; short labels may use "SMB".
- **LGS:** "إيقاف ضخ الأنسولين عند انخفاض السكر", "إيقاف سكر الدم المنخفض" (wrong: "stopping low BG"),
  "توقف مؤقت بسبب الإنخفاض", "وضع إيقاف سكر الدم المنخفض". Choice: إيقاف الضخ عند انخفاض السكر (LGS).
- **IC:** "معامل الكربوهيدرات" (ic_label) vs "نسبة الكربوهيدرات إلى الأنسولين" (reversed) vs "نسبة
  الأنسولين إلى الكربوهيدرات". Choice: نسبة الأنسولين إلى الكربوهيدرات (IC) in prose, label as app.
- **Settings vs Configuration:** both "الإعدادات" (nav_configuration and menu_settings). Two
  different screens with one name. Choice: Configuration = التهيئة. (chosen)
- **Objectives vs targets:** both "الأهداف" (objectives, loop_status_targets). Choice: keep the app
  word; in prose always "الهدف 3" with the number for an objective, "هدف سكر الدم" / "الهدف المؤقت"
  for a glucose target. (chosen; a separate word such as "المراحل" would need an app change)
- **Automation:** "الأتمتة" vs "أتمتة" vs "الوضع التلقائي" (wrong, means "automatic mode"). Choice:
  الأتمتة.
- **Pairing:** "الاقتران" (44) vs "إقتران" (13, wrong hamza) vs "ربط". Choice: الاقتران; "إقران X" for
  the transitive "Pair X".
- **Upload:** "رفع" (14) vs "تحميل" (7, also means download). Choice: رفع.
- **Pump driver:** "برنامج تشغيل المضخة" vs "مشغل المضخة" vs pump_driver_changed "تم تغيير المضخة"
  ("the pump was changed", wrong). Choice: برنامج تشغيل المضخة.
- **Infusion set:** "مجموعة الضخ" vs "مجموعة الحقن". Choice: مجموعة التسريب. (chosen)
- **Site change:** "تغيير القنية" (uel_site_change) vs "تغيير الموقع" vs "تغيير موضع تركيب قنية".
  Choice: تغيير موضع القنية. (chosen)
- **Prime/Fill:** "تجهيز" (13) vs "التمهيد" vs "تمهيد/ملء". Choice: تجهيز / تعبئة.
- **Superbolus:** "جرعة فائقة" vs "الجرعة الكبيرة الفائقة" vs "الجرعة الخارقة". Choice: الجرعة الفائقة.
- **Time shift:** "إزاحة الوقت" (main label) vs "تحويل الوقت" (4). Choice: إزاحة الوقت.
- **Silence:** "صامت" (adjective) on buttons vs "كتم" vs "إسكات". Choice: كتم.
- **Complication:** "التعقيد" (8) and "المضاعفة" (5), both wrong. Choice: عنصر واجهة الساعة. (chosen)
- **Home:** main screen = الرئيسية (chosen). "المنزل" (a house) is right only for the scene icon
  label home_icon_label, a place next to Work / School / Hotel. (2026-11-28)
- **Units:** "وحدة" everywhere, but short_status_last_bolus keeps "U" ("%1$sU"); mg/dL as
  "ملليغرام/ديسيلتر" (app units) vs "ملجم/ديسيلتر" and "ملغ" in prose; "3 وحدة/دقيقة". Choice: the
  app unit strings (Style).
- **Percent:** "%" (46 strings with %%) vs "٪" (24). Choice: %.
- **Tashkeel:** 557 strings with vowel marks next to the same words without. Choice: no marks.
- **Address:** mostly "قم بـ" / "يرجى"; one feminine "قومي". Choice: masculine singular + "يرجى".

Wrong strings seen while building this (report or fix with `app_fix.js`):
- plugins/sync smscommunicator_carbs_reply_with_code: "%1$d" became "%1$g" (wrong format code; an
  integer with %g crashes the formatter). Should keep %1$d.
- wizard_ecarbs: "+\%3$d" has a stray backslash; wizard_result_ecarbs uses "\" instead of "/".
- units_format_mgdl, units_format_mgdl_range: two spaces before the unit.
- alarm_notification_desc_warning_low_battery: "البيانات منخفضة البطارية" ("the data low battery").
- loop_suspended_by_dst: "تم إيقاف الحلقة المؤقتة" ("the temporary loop was stopped"); should be
  "تم تعليق الحلقة بسبب التوقيت الصيفي (DST)".
- objectives2_internalstorage: folder name "preferences" translated as "التفضيلات" (must stay
  "preferences", it is the name on disk).
- pump_driver_changed: "تم تغيير المضخة" - should be "تم تغيير برنامج تشغيل المضخة".
- graph_series_activity "فعالية الأنسولين" is fine (insulin activity curve); temp_target_activity
  "نشاط" is the TT preset - keep them apart.

## Decisions
- 2026-11-28: glossary built from the unapproved ar app strings (no proofreader yet). Every
  `(chosen)` term is best effort and open for a native proofreader to change.
- 2026-11-28: Western digits, decimal point, "%" not "٪", Arabic comma and question mark, no
  tashkeel - as the majority of the app strings.
- 2026-11-28: address with the masculine singular imperative and "يرجى", as the app; buttons as
  verbal nouns.
- 2026-11-28: bolus = جرعة / جرعة الأنسولين; "جرعة أنسولين الوجبات" is a meaning error for a generic
  bolus and should be fixed in the app (about 100 strings).
- 2026-11-28: Configuration = التهيئة, so it is not the same word as Settings (الإعدادات).
- 2026-11-28: Objectives keep the app word "الأهداف"; prose names an objective always with its number.
- 2026-11-28: abbreviations (IOB, COB, SMB, ISF, IC, DIA, TDD, CGM) stay Latin, next to the Arabic
  term at first use, as the app does.

## Added 2026-11-28 (app review round)

Terms from the review of all unapproved app strings (13 review parts + 1 missing part). Best effort,
no native proofreader yet.

### Decisions made in the review
- bolus = جرعة / الجرعة; meal bolus = جرعة الوجبة (never "جرعة أنسولين الوجبات" for a bolus that is
  not for a meal) (2026-11-28)
- extended bolus = الجرعة الممتدة (2026-11-28)
- SMB = الجرعات التصحيحية الصغيرة (SMB) (2026-11-28)
- IOB = الأنسولين النشط (2026-11-28)
- COB = الكربوهيدرات المتبقية (2026-11-28)
- LGS = إيقاف الضخ عند انخفاض السكر (LGS) (2026-11-28)
- Cartridge = الخرطوشة (2026-11-28)
- Pair = إقران (transitive, "Pair X") / اقتران (noun, pairing) (2026-11-28)
- token = الرمز المميز (token) (2026-11-28)
- upload = رفع (2026-11-28)
- CU/h and U%1$d (insulin concentration, U100) stay Latin, as in all other languages; CU must stay
  different from U = وحدة (2026-11-28)
- No tashkeel: the final scan removed the damma, kasra and needless shadda that were left
  (استُبدلت، تُربط، سيُطلب، ألغِ، يقيّد، مركّبة). A shadda stays where the word is ambiguous
  without it: مشغّل (trigger), معرّف (identifier), عطّل / فعّله / شغّل / عدّل / تذكّر (imperatives),
  عليّ. (2026-11-28)

### Terms
Bolus progress = تقدم الجرعة
ambient (watch always-on mode) = وضع العرض الدائم
Ring History (watchface) = سجل دائري
Last Enact = آخر تنفيذ
Free amount (wear) = كمية مخصصة
Preset N = إعداد مسبق N
Start fresh = البدء من جديد
Rig (uploader device) = جهاز الرفع (Rig)
widget (home screen) = أداة (AAPS widget = أداة AAPS)
BG meter (glucose type) = جهاز قياس السكر
site location (site rotation) = موضع التركيب
eA1c = السكر التراكمي المقدر (eA1c)
HbA1c (label) = السكر التراكمي (HbA1c)
Status synthesis (watchface) = ملخص الحالة
Hardware (Hw, RileyLink firmware line) = العتاد
Software / Hardware 4b6b Encoding = ترميز برمجي 4b6b / ترميز عتادي 4b6b
Clear Bolus Block = إزالة حظر الجرعة
unilateral deactivation = إلغاء التفعيل من جانب واحد
backup pump = المضخة الاحتياطية
Multiwave bolus = جرعة متعددة الموجات
Combo Bolus (careportal) = جرعة مركبة
Missed Bolus = جرعة فائتة
Prime bolus = جرعة التجهيز
Configure for <sound/vibration/silent> (Equil alarm) = الضبط على ...
Snooze (action in a message) = اختر غفوة
Total delivered = إجمالي ما تم ضخه
Cartridge not inserted = الخرطوشة غير مركبة
basal profile = ملف الأنسولين القاعدي
LOT Number = رقم الدفعة LOT
Sequence Number (pod) = رقم التسلسل (not "الرقم التسلسلي" = serial number)
Pod Hard End = الإيقاف النهائي للمضخة اللاصقة
Bluetooth bonding = ربط البلوتوث (kept app word; different from pairing الاقتران)
in %1$.0f days (future) = خلال %1$.0f يوم
%1$d days (unit format) = %1$d يوم (like دقيقة / ساعة)
kg = كغ (like غ)
Luteal phase = الطور الأصفري (was "المرحلة الصفرية" = "zero phase", wrong)
biometric = البيومترية
Feeling low / Feeling high (careportal) = شعور بانخفاض السكر / شعور بارتفاع السكر
Falling asleep (careportal) = الخلود إلى النوم
XXX REMOVED (user entry log) = تمت إزالة XXX
Objective unstarted = إلغاء بدء الهدف
Absolute insulin (graph, short ABS) = الأنسولين المطلق / أنسولين مطلق
Unattended (export) = دون تدخل المستخدم
Range for visualization = نطاق العرض البياني
removing records (client roles) = حذف الإدخالات
Tuned (Autotune profile name) = مضبوط
keyring = مدير مفاتيح keyring
Home (scene icon label home_icon_label, a place) = المنزل

### For a native speaker to check
- scene_chain arrows: which arrow (← or →) reads as "then" in a right-to-left chain of scenes.
- OTP check result "OK" = صحيح (means "correct", not the button موافق) - is this natural?
- UKF_name (the UKF smoothing plugin name): translated or kept Latin - check the wording.
- bolus snooze (pause of bolus reminders / alarms) - check the chosen wording.
- Configuration = التهيئة (chosen to differ from Settings = الإعدادات) - is it clear to users?
- complication (watch) = عنصر واجهة الساعة (Complication) - is it clear, or is there a usual Arabic
  Wear OS word?
- Home = الرئيسية for the main screen vs المنزل for the scene place label - check both.

## Added 2026-12-25

- Resistant +x% (chip) = مقاوم +%1$d%%
- Sensitive −x% (chip) = حساس −%1$d%%
- Ends (scene) = وقت الانتهاء
- Ongoing (one-off scene, always has an end) = الجاري
- slow absorption = امتصاص بطيء
- Liquor = مشروب كحولي قوي
- Load target from = تحميل الهدف من
- Status lights settings = إعدادات مؤشرات الحالة
- Overview watchface = واجهة ساعة النظرة العامة
- Glucose circle (watch) = دائرة سكر الدم
- Insulin now (watch) = الأنسولين الآن
- %1$s copy %2$d = نسخة %2$d من %1$s
