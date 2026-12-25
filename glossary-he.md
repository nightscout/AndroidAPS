# Hebrew wiki and app glossary (AndroidAPSdocs + AndroidAPS, language he)

Style (user decision 2026-10-31): simple, clear modern Hebrew, short sentences, common words.
Gender-neutral: address the reader with infinitive or impersonal forms ("יש ללחוץ", "לבחור את…",
"ניתן להגדיר"); where an imperative is needed, use plural ("לחצו", "בחרו"). Never masculine-only or
feminine-only singular forms. Buttons and short labels: infinitive or noun ("שמירה", "ביטול", "להפעיל").
Text quoted from the app keeps the app's own wording.
Product names, plugin names and abbreviations stay in Latin letters (AAPS, Nightscout, xDrip,
Tidepool, GitHub, Android Studio, AAPS Builder, Autosens, SMB, IOB, COB, ISF, IC, CGM, TDD, DIA).
Numbers: decimal point as in Israeli usage (5.5), units mmol/L and mg/dL in Latin letters as on screen
(app format strings win), insulin units as the app shows them (check `format_insulin_units` in
app_all.json). Time: שעות / דקות in text. Quotes "…".
Keep "AAPS" (never "AndroidAPS" unless the source says so).
Right-to-left: write natural Hebrew; never reorder or reverse Latin words, numbers, tags, links,
placeholders or Markdown; they stay exactly as in the English.
UI labels: use the app's Hebrew string in bold, exactly as on screen. Current Hebrew app strings from
Crowdin are in <WORK>/app_all.json ({key,en,tr}). If a label looks clearly wrong, use correct
Hebrew and report it as APP bug.
Labels of English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays) stay English
in bold; a short Hebrew explanation in brackets is fine.

## Terms (app words win; add new ones here as they are decided)
loop = לולאה; closed loop = לולאה סגורה; open loop = לולאה פתוחה
bolus = בולוס; basal = בזאלי; temp basal = בזאלי זמני; insulin = אינסולין; pump = משאבה
carbs = פחמימות; profile = פרופיל; target = יעד; temp target = יעד זמני
BG / blood glucose = רמת סוכר בדם (BG); sensor = חיישן; Objectives = see app (`objectives`)
SMS commands, JSON keys, anchors, code, image names: unchanged.

## Links to other wiki pages
Link text that names another page must use that page's Hebrew title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Right-to-left decisions (2026-10-31)
- UI paths: write the arrow as ← (ניהול ← פרופיל); keep &#062; entities unchanged.
- "on the right of / left of" a control: write ליד (layout is mirrored); keep left/right only when describing a screenshot.
- Autotune plugin label = כוונון אוטומטי (app); Autotune in running text stays Latin.

## Added 2026-11-07 (ConfigBuilder rewrite, AAPSClient iOS)
How can I donate? = איך אפשר לתרום כסף? (the heading "How do I participate?" = איך משתתפים?)
Websockets are **mandatory** = Websockets הם **חובה**
tab switcher = מחליף הכרטיסיות; address bar = שורת הכתובת; copy icon = סמל ההעתקה
build variants = וריאנטים של בנייה
TransferringAndInstallingAaps.md link text = העברה והתקנה (page title not approved yet)
top-left = בפינה העליונה (corner not named, the layout is mirrored)

## Added 2026-11-08 (Dexcom Notification Reader, alarm settings)
Notification Reader = קורא התראות; Permissions required = נדרשות הרשאות; Notification Access = גישה להתראות; Allow = מתן הרשאה (app)
Mute for 5 minutes / Silence alarm / Silence and close = השתקה ל-5 דקות / השתקת ההתראה / השתקה וסגירה (app)
Override Do Not Disturb = עקיפת מצב 'נא לא להפריע'; AAPS alarms = התראות AAPS (app)
backfill = השלמת נתונים בדיעבד (backfill); trend arrow = חץ מגמה; uploader = המעלה (uploader)
Vibration = רטט; Volume = עוצמת קול; phone's alarm volume = עוצמת הקול של השעון המעורר בטלפון
trusted source link text = מקור מהימן לערכי סוכר

## Added 2026-11-28 (Omnipod 5, AP550)
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.
personal certificate = תעודה אישית; certificate (Omnipod 5) = תעודה; engineering mode = מצב הנדסה
pair with a pod = לבצע צימוד עם פוד; pair wizard = אשף הצימוד; Discarding a pod = השלכת פוד
grace period = תקופת חסד; two-factor authentication = אימות דו-שלבי; prompt (pump screen) = הודעה
infusion set = סט העירוי; tubing = צינור; cannula = צינורית (app)
Pump History = היסטוריית המשאבה (app); Pod Error = שגיאת פוד (app); Occlusion Detected = זוהתה חסימה (app)
Config Builder = הגדרות תצורה (app; the screen is now called Configuration)
Timezone traveling with pumps (link text) = נסיעות בין אזורי זמן עם משאבות

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- Omnipod 5: Import certificate = ייבוא תעודה; Omnipod 5 certificate imported = תעודת Omnipod 5 יובאה; Error importing certificate = שגיאה בייבוא התעודה; Unable to connect. = לא ניתן להתחבר.
- Omnipod 5 faults: Blockage detected = זוהתה חסימה; Pod Out of Insulin = נגמר האינסולין בפוד; Pod Shut-Off = הפוד כבה
- AP550: Insulin pump not bound = משאבת האינסולין לא מצומדת; Scan = סריקה; QR code scan = סריקת קוד QR; Pump pair successes = צימוד המשאבה הצליח
- AP550: Stop / Resume pump Injection = עצירת הזרקה במשאבה / חידוש הזרקה במשאבה; Connect Status = מצב חיבור; Pair a different pump = צימוד משאבה אחרת; Switching phone = החלפת טלפון
- AP550: Turn pump sound on/off = הפעלה/כיבוי של צליל המשאבה; Visualize basal as percentage = הצגת בזאלי באחוזים; Hypoglycemia risk alert = התראת סיכון להיפוגליקמיה
- AP550: 4-hour / Daily total bolus limit = מגבלת סך הבולוס ל-4 שעות / מגבלת סך הבולוס היומית; basal step / bolus step = צעד בזאלי / צעד בולוס

To check:
- conflict: Bluetooth: page used "בלוטות'" in AP550 driver labels (and "Bluetooth" in a link title), glossary keeps product names in Latin letters: Bluetooth
- conflict: CGM (link text to Getting-Started/CompatiblesCgms.md): page used "מערכת לניטור רציף של גלוקוז (CGM)", glossary keeps CGM in Latin letters (the page title is not approved yet)

## Added 2026-11-29 (review of unapproved wiki strings)
- build variant = וריאנט בנייה (singular); variant (link text) = וריאנט
- Extended bolus = בולוס ממושך (app; not "בולוס מושהה" or "בולוס מורחב")
- Average smoothing = החלקת ממוצע (app)
- Low reservoir alarm = התראת כמות אינסולין נמוכה (app)
- Disconnect pump = ניתוק המשאבה (app); Suspend = השהיה (app)
- Profile Helper = עוזר הפרופילים (app); Enable SMB after carbs = הפעלת SMB אחרי פחמימות (app)
- Objective 1 title = משימה 1: הגדרת תצוגה וניטור (app wording)
- hypo temp target (prose) = יעד זמני להיפוגליקמיה
- Glucose targets (profile heading) = יעדי סוכר
- Password and PIN retention (heading) = משך שמירת הסיסמה וה-PIN (app label without [s])
- pills (Nightscout) = תגיות מידע
- pull request = בקשת משיכה (PR)
- complication (Wear OS) = complication (kept in Latin letters, as the wiki has it)

## Android menu names (2026-11-29)
Android and Google system menus, buttons and paths are translated with the usual Android wording of this language, the same word everywhere. Not checked on a real phone yet.
- Settings (Android menu) = הגדרות (not checked on a phone)
- About phone (Android menu) = מידע על הטלפון (not checked on a phone)
- Software information (Samsung menu) = מידע על התוכנה (not checked on a phone)
- Build number (Android menu) = מספר Build (not checked on a phone)
- Developer options (Android menu) = אפשרויות למפתחים (not checked on a phone)
- Auto system update (Android menu) = עדכוני מערכת אוטומטיים (not checked on a phone)
- USB debugging (Android menu) = ניפוי באגים ב-USB (not checked on a phone)
- Wireless debugging (Android menu) = ניפוי באגים אלחוטי (not checked on a phone)
- ADB debugging (Wear OS menu) = ניפוי באגים ב-ADB (not checked on a phone)
- Pair new device (Android menu) = התאמה של מכשיר חדש (not checked on a phone)
- Apps from unverified developers (Android menu) = אפליקציות ממפתחים לא מאומתים (not checked on a phone)
- Apps (Android menu) = אפליקציות (not checked on a phone)
- See all apps (Android menu) = הצגת כל האפליקציות (not checked on a phone)
- App info (Android menu) = פרטי האפליקציה (not checked on a phone)
- Force stop (Android menu) = עצירה ידנית (not checked on a phone)
- Storage (Android menu) = אחסון (not checked on a phone)
- Clear cache (Android menu) = ניקוי המטמון (not checked on a phone)
- Uninstall (Android menu) = הסרת התקנה (not checked on a phone)
- OK (Android button) = אישור (not checked on a phone)
- Battery (Android menu) = סוללה (not checked on a phone)
- App battery usage (Android menu) = שימוש בסוללה של האפליקציה (not checked on a phone)
- Unrestricted (Android menu) = ללא הגבלה (not checked on a phone)
- Not optimized (Android menu, old versions) = ללא אופטימיזציה (not checked on a phone)
- Allow background usage (Android menu) = הרשאה לשימוש ברקע (not checked on a phone)
- Notifications (Android menu) = התראות (not checked on a phone)
- All AAPS notifications (Android menu) = כל ההתראות של AAPS (not checked on a phone)
- Permissions (Android menu) = הרשאות (not checked on a phone)
- Nearby devices (Android permission) = מכשירים בקרבת מקום (not checked on a phone)
- Allow all the time (Android permission) = הרשאה כל הזמן (not checked on a phone)
- Allow from this source (Android menu) = הרשאה מהמקור הזה (not checked on a phone)
- Allow notification access (Android menu) = מתן גישה להתראות (not checked on a phone)
- Controlled by Restricted Setting (Android menu) = נשלט על ידי הגדרה מוגבלת (not checked on a phone)
- Allow restricted settings (Android menu) = התרת הגדרות מוגבלות (not checked on a phone)
- Forget (Android Bluetooth button) = ביטול התאמה (not checked on a phone)
- System (Wear OS menu) = מערכת (not checked on a phone)
- About (Wear OS menu) = מידע כללי (not checked on a phone)
- Versions (Wear OS menu) = גרסאות (not checked on a phone)
- About watch (Samsung watch menu) = אודות השעון (not checked on a phone)
- Software info (Samsung watch menu) = מידע על התוכנה (not checked on a phone)
- Software version (Samsung watch menu) = גרסת תוכנה (not checked on a phone)
- Android menu paths in Hebrew text: English name with Hebrew in brackets replaced by the Hebrew name only; arrow → in a path changed to ←; &#062; / &gt; / > kept as they were.

## Added 2026-12-25

- Resistant +x% (chip) = תנגודת +%1$d%%
- Sensitive −x% (chip) = רגיש −%1$d%%
- Ends (scene) = מסתיים
- Ongoing (one-off scene, always has an end) = מתמשך
- slow absorption = ספיגה איטית
- Liquor = משקה חריף
- Load target from = טעינת יעד מתוך
- Status lights settings = הגדרות אורות חיווי
- Compatible phones (wiki page title) = טלפונים תואמים
- Food is shared through Nightscout (wiki heading) = המזון משותף דרך Nightscout
- Overview watchface = פני שעון של המסך הראשי
- Glucose circle (watch) = מעגל סוכר
- Insulin now (watch) = אינסולין עכשיו
- %1$s copy %2$d = %1$s (עותק %2$d)
