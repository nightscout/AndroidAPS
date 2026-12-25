# Hungarian glossary (AndroidAPS app + AndroidAPSdocs wiki, language hu)

Built 2026-11-28 from the hu app strings on Crowdin (<WORK>/app_all.json: 856 translated strings,
about 10 % of the app; about 480 of them approved, as the values-hu-rHU files in the repo show).
Approved strings win over unapproved ones. Many core v4 words (Overview, Manage, QuickWizard, scene,
running mode, master/client, Objectives) have no Hungarian string yet.

**Every line marked "(chosen 2026-11-28, best effort)" is a choice made without a Hungarian app
string and without a native speaker.** Search for "chosen 2026-11-28" to find and change them all.
Not yet reviewed by a native speaker.

## Style
- Simple, clear standard Hungarian. Short sentences, common words. Write for a school-level reader.
- Address the reader formally (magázás), with the verb in 3rd person and without the pronoun "Ön"
  where possible: "Ellenőrizze a pumpát", "Kattintson ide", "Engedélyezze a pumpán", "Nyisson új
  hibajegyet" (app, ~10 strings). This is also what Google's Hungarian Android UI does. Never
  tegezés ("kihagyhatod", "tudod" in syncinfotext is an error).
  "Kérjük, …" is fine in warnings; do not add it to every sentence.
- Buttons and menu items: noun form in -ás/-és, as Hungarian Android does: "Mentés", "Törlés",
  "Bezárás", "Megerősítés", "Kilépés", "Leállítás", "Folytatás", "Frissítés", "Párosítás indítása".
  Fixed short forms that stay: "Mégse" (Cancel), "OK", "Igen", "Nem", "Tovább" (Next), "Vissza"
  (Back/Prev), "Kész" (Done), "Be" / "Ki" (On/Off). The app also has bare verb stems ("Bezár",
  "Megerősít", "Kilép", "Leállít", "Némít", "JÓVÁHAGY", "BEFEJEZ") - see App inconsistencies.
  (chosen 2026-11-28, best effort)
- Status words: past participle: "Felfüggesztve", "Kapcsolódva", "Engedélyezve", "Megszakítva" (app).
- Sentence case: only the first word of a label has a capital ("További számlap-beállítások", not
  "További Számlap beállítások"; "Max. bólus", not "Max. Bólus").
- Compound words are written as one word, as Hungarian spelling rules want: profilváltás,
  kanülcsere, elemcsere, bázisprofil, bázisérték, pumpaállapot, tartálycsere. The app often splits
  them ("Profil váltás", "Bázis profil", "Kanül csere") - new text: one word.
- Suffixes: with a hyphen after abbreviations and after names that end in a sign or a silent
  letter: NS-ben, VC-t, SMB-t, ISF-et, AAPS-t, AAPS-ben, xDrip+-ba, xDrip+-ból. Directly after normal
  names: Tidepoolba, Nightscoutból (the app mixes "Tidepoolban" and "Tidepool-ban").
- Numbers: decimal comma (5,5 mmol/l; 0,7; 1,2 E/ó), as most app strings do ("0,7", "00,0",
  "0,00U"). The app also has "3.0 (AMA)" - an error. Space between number and unit: "5 E",
  "30 perc", "10 g". Percent without space: 20%, with suffix 20%-os (app "20%%-os").
- Units:
  - Insulin unit: **E** (egység), as the approved units_short "E", "%1$.2f E", "E/ó", "g/E". It is
    the word Hungarian pump and pen manuals use. Never "U" in Hungarian text. Two approved strings
    use a Cyrillic "Е" that only looks like E (insulin_unit_shortname, no_iob_u) - fix them.
  - Rate: E/ó (units per hour, app profile_ins_units_per_hour). IC: g/E.
  - Glucose: mmol/l and mg/dl (lower-case l and dl, as Hungarian medical texts write them).
    (chosen 2026-11-28, best effort; no app string has the unit yet)
  - Time: ó (hour), perc / short p (minute), mp (second), nap (day), hét (week) (app).
  - Carbs: g.
- Quotes: the app uses straight "..." (keep it in app strings). In the wiki use „…”.
- Keep "AAPS" (never "AndroidAPS" unless the source says so).
- Kept in English (as the app does): AAPS, AAPSClient, Loop (name of the loop and its plugin),
  SMB, IOB, COB, ISF, IC, DIA, TDD, UAM, BGI, TIR, HbA1c, Autosens, Autotune, DynISF, OpenAPS
  SMB/AMA, Nightscout, NS, NSClient, Tidepool, xDrip+, BYODA, CGM, Careportal, Wear OS, PIN, OTP,
  SMS, Bluetooth, WiFi, firmware, widget, plugin, Pod, RileyLink/OrangeLink/EmaLink, Open Humans.
- UI labels in the wiki: the app's Hungarian string in bold, exactly as on screen. If the app label
  is clearly wrong (typo, wrong meaning), use correct Hungarian and report it as APP bug.
- English-only tools (GitHub, Android Studio, AAPS Builder, pump displays): English label in bold,
  a short Hungarian explanation in brackets is fine.
- SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (EN = hu). The app label wins for UI words.

### Loop and algorithm
loop (the AAPS loop, plugin, menu) = Loop (app loop, status_loop, "Loop engedélyezve", "Loop állapot")
closed loop = zárt hurok (app closedloop "Zárt hurok")
open loop = nyílt hurok (app openloop "Nyílt hurok")
hybrid closed loop = hibrid zárt hurok (chosen 2026-11-28, best effort)
looping (using the loop) = a Loop használata (chosen 2026-11-28, best effort)
Low Glucose Suspend (LGS) = Felfüggesztés alacsony VC-nél (LGS) (app "Alacsony SZG felfüggesztés" - see inconsistencies) (chosen 2026-11-28, best effort)
running mode = működési mód (chosen 2026-11-28, best effort)
simple mode = egyszerű mód (chosen 2026-11-28, best effort)
APS mode = APS mód (app target_only_aps_mode)
suspend loop = Loop felfüggesztése; loop suspended = Loop felfüggesztve (app "felfüggesztés")
resume loop = Loop folytatása (app resume "Folytatás")
disable loop = Loop letiltása (chosen 2026-11-28, best effort)
SMB = SMB; Enable SMB = SMB engedélyezése
UAM = UAM; unannounced meal = be nem jelentett étkezés (chosen 2026-11-28, best effort)
Autosens = Autosens (app); sensitivity = érzékenység (app); sensitivity detection = érzékenység észlelése (app)
Dynamic ISF / DynISF = dinamikus ISF (DynISF)
deviation = eltérés (app)
delta = különbség (label Különbség); avg delta = átlagos különbség (changed 2026-11-28: 3 approved strings use Különbség)
prediction = előrejelzés; prediction lines = előrejelzési vonalak (chosen 2026-11-28, best effort)
eventual BG = várható VC (chosen 2026-11-28, best effort)
smoothing = simítás (app "Exponenciális simítás", "Nincs simítás")
constraint / limit = korlát (app "korlát"); hard limit = szigorú korlát (chosen 2026-11-28, best effort)
max basal = max. bázis (app); max IOB = max. IOB
algorithm = algoritmus (app)
plugin = plugin (app "Plugin verzió")
request (loop) = kérés (app "TBR kérések")

### Glucose, carbs, insulin
BG / blood glucose = VC (label, app bg_label) / vércukor (prose, app "Vércukor értékek")
glucose = glükóz (app); BG value = VC-érték (app "VC érték"); BG source = VC-forrás
BG check / fingerstick = ujjbegyes mérés (chosen 2026-11-28, best effort); meter = mérő (app bg_meter)
target = célérték (app target, temp_target); label "Cél" (app target_label)
target range = céltartomány; in range = tartományban (app); time in range = tartományban töltött idő (TIR)
low / high / very high = alacsony / magas / nagyon magas (app)
hypo / hypoglycemia = hipó / hipoglikémia (chosen 2026-11-28, best effort; app TT preset "Hypo")
hyper / hyperglycemia = hiperglikémia
missed BG readings = hiányzó VC-adatok (app missed_bg_readings)
carbs = szénhidrát (app carbs, activity_carb); carbohydrates = szénhidrátok
COB = COB; in prose: aktív szénhidrát (COB) (chosen 2026-11-28, best effort)
IOB = IOB; in prose: aktív inzulin (IOB) (app iob_label "Aktív inzulin (IOB)")
Basal IOB / Bolus IOB = Bázis IOB / Bólus IOB (app)
eCarbs / extended carbs = elnyújtott szénhidrát (eCarbs) (chosen 2026-11-28, best effort)
meal = étkezés (app); food = étel (app uel_food)
absorption = felszívódás (app); carb absorption = szénhidrát-felszívódás (app)
insulin = inzulin (app)
ISF = ISF; long: inzulinérzékenységi faktor (chosen 2026-11-28, best effort)
IC / I:C = IC; long: inzulin-szénhidrát arány (chosen 2026-11-28, best effort)
DIA = DIA; long: inzulinhatás időtartama (chosen 2026-11-28, best effort)
peak time = csúcsidő (app insulin_peak_time "Csúcsidő [perc]")
TDD = TDD (app combov2, format_with_tdd); Total Daily Dose = napi összinzulin (app total_daily_doses)
units (insulin) = egység (app units "Egység"); short E; U/h = E/ó
insulin concentration = inzulinkoncentráció (chosen 2026-11-28, best effort)
calibration = kalibrálás (app calibration)
sensor = szenzor (app); CGM = CGM (app)
sensor change = szenzorcsere; sensor insert = szenzor behelyezése (chosen 2026-11-28, best effort)
direction arrow / trend arrow = trendnyíl (app "Trend nyíl")

### Bolus, basal, targets, profile
bolus = bólus (app); boluses = bólusok
deliver / delivery = bead / beadás (app "Bólus beadása", "Add be most")
meal bolus = étkezési bólus (app); correction bolus = korrekciós bólus (app)
extended bolus = kiterjesztett bólus (app)
superbolus = szuperbólus (app)
cancel bolus = bólus megszakítása (app "Bólus megszakítva")
basal = bázis (app); basal rate = bázisütem (app basal_long_label)
basal profile = bázisprofil (app "Bázis profil"); basal pattern (Medtronic) = bázisséma (app)
temp basal / TBR = átmeneti bázis (app, 10 strings); short label ÁB (app medtronic)
zero temp = nulla átmeneti bázis (chosen 2026-11-28, best effort)
cancel temp basal = átmeneti bázis leállítása (app canceling_tbr_failed "leállítása")
temp target / TT = átmeneti célérték (app temp_target); short label ÁC (app tt_label)
Eating soon (TT) = Közeli étkezés (app start_eating_soon_tt)
Activity (TT) = Mozgás (app start_activity_tt); exercise (Careportal) = testmozgás (app)
Hypo (TT) = Hipó (chosen 2026-11-28, best effort; app "Hypo")
preset = előbeállítás (chosen 2026-11-28, best effort; app "Előre beállított 1")
profile = profil (app); local profile = helyi profil (chosen 2026-11-28, best effort)
profile switch = profilváltás (app "Profil váltás", spelled apart - see inconsistencies)
Activate profile = Profil aktiválása (chosen 2026-11-28, best effort)
percentage = százalék (app); time shift = időeltolás (app timeshift_label)
Profile helper = Profilsegéd (app nav_profile_helper)
wizard / bolus wizard (calculator) = bóluskalkulátor (chosen 2026-11-28, best effort)
QuickWizard = Gyorskalkulátor (chosen 2026-11-28, best effort)
setup wizard = beállítási varázsló (chosen 2026-11-28, best effort)

### Pump and devices
pump = pumpa (app; never "szivattyú")
pump driver = pumpameghajtó (app "Pumpa meghajtó"); driver = meghajtó (app)
virtual pump = virtuális pumpa (app)
pod (Omnipod) = Pod (app "Pod nem elérhető"); Pod-ot, Pod-ban
patch pump = tapaszpumpa (chosen 2026-11-28, best effort)
patch (EOPatch device) = patch (chosen 2026-11-28, best effort)
reservoir / insulin cartridge = tartály / inzulintartály (app combov2, careportal; app also "patron")
reservoir level = tartályszint (app "tartály szintje")
cannula = kanül (app)
infusion set = szerelék / infúziós szerelék (app combov2 "Szerelék"; app also "infúziós készlet")
tubing = cső (chosen 2026-11-28, best effort)
prime = légtelenítés (app); fill = feltöltés (app); Prime/Fill = Légtelenítés/Feltöltés (app)
site change (pump) = kanülcsere (app careportal_pump_site_change, record_pump_site_change)
cartridge change = tartálycsere (app "Inzulin tartály csere")
occlusion = elzáródás (app)
battery (pump, RileyLink, replaceable) = elem (app "Elem lemerült", "RileyLink elem")
battery (phone, watch, rig, rechargeable) = akkumulátor (app "Telefon akkumulátor")
battery change = elemcsere (app); battery level = töltöttségi szint (app)
pair / pairing = párosít / párosítás (app); unpair = párosítás törlése (app combov2_unpair_pump_title)
connect / connected = csatlakozik / kapcsolódva (app); connection = kapcsolat (app)
disconnect pump = pumpa leválasztása (chosen 2026-11-28, best effort)
reconnect pump = pumpa újracsatlakoztatása (app reconnect)
suspend (pump) = felfüggesztés; suspended = felfüggesztve (app); resume = folytatás (app)
scan = keresés (app "Keresés", "Pumpa keresése")
serial number = sorozatszám (app); firmware = firmware (app "Firmware verzió")
history = előzmények (app "Pumpa előzmények"); event = esemény (app)
pump status = pumpaállapot (app "Pumpa állapot")

### Alarms and notifications
alarm = riasztás (app alarm); alert (pump) = riasztás (app "Combo riasztás")
warning = figyelmeztetés (app)
urgent alarm = sürgős riasztás (chosen 2026-11-28, best effort)
notification = értesítés (app)
snooze = szundi (app snooze; also the Android word)
mute = némítás; Mute for 5 minutes = Némítás 5 percre (app mute5min)
status lights = állapotjelzők (chosen 2026-11-28, best effort; app statuslights "Állapot kijelzés")

### Screens, menus, actions
Overview = Áttekintés (chosen 2026-11-28, best effort)
Manage (sheet) = Kezelőpanel (chosen 2026-11-28, best effort; must differ from Kezelések = Treatments)
Treatments = Kezelések (app menu_treatment "Kezelés")
treatment = kezelés (app)
Careportal = Careportal (app); note = jegyzet (app careportal_note)
announcement = közlemény (app); question = kérdés (app)
Objectives = Célkitűzések (app syncinfotext "célkitűzéseket", typo there)
objective N = N. célkitűzés (chosen 2026-11-28, best effort). Note: "célkitűzés" (objective) and
"célérték" (glucose target) are kept apart on purpose; never use "cél" alone for an objective.
Automation = Automatizálás (app); trigger = kiváltó esemény (chosen 2026-11-28, best effort)
condition = feltétel (app); action = művelet (chosen 2026-11-28, best effort)
task = feladat (app taskname)
scene = jelenet (chosen 2026-11-28, best effort)
Preferences / Settings = Beállítások (app)
Config Builder = Konfigurációkészítő; Configuration = Konfiguráció (chosen 2026-11-28, best effort)
Maintenance = Karbantartás (chosen 2026-11-28, best effort)
Export settings / Import settings = Beállítások exportálása / Beállítások importálása (app)
export / import = exportálás / importálás (app)
Reset databases = Adatbázisok alaphelyzetbe állítása (app nav_resetdb, typo "Aadatbázisok" there)
Reset to defaults = Alapértelmezett értékek visszaállítása (app)
History browser = Előzményböngésző (chosen 2026-11-28, best effort)
Statistics = Statisztikák (app)
user entry = egyéni bejegyzés (app user_entry)
log / logs = napló / naplófájlok (app "Napló törlése", "Naplófájlok")
master password = mesterjelszó (app master_password)
password = jelszó (app); PIN = PIN (app)
settings protection / bolus protection = beállításvédelem / bólusvédelem (app "Beállítás védelem")
Cancel = Mégse (app); OK = OK (app); Yes / No = Igen / Nem (app)
Save = Mentés (app); Close = Bezárás (app "Bezár"); Exit = Kilépés (app "Kilép")
Next = Tovább (app); Previous / Back = Vissza (app); Finish = Befejezés (app "BEFEJEZ")
Confirm = Megerősítés (app "Megerősít", "JÓVÁHAGY")
Refresh = Frissítés (app); Retry = Újra (chosen 2026-11-28, best effort)
Stop = Leállítás (app "Leállít"); Edit = Szerkesztés (app "SZERK")
Delete / Remove = Törlés / Eltávolítás (app "ELTÁVOLÍTVA")
Default = Alapértelmezett (app); None = Nincs (app "Semmi" - see inconsistencies)
Enable / Disable = Engedélyezés / Letiltás; enabled / disabled = engedélyezve / letiltva (app)
On / Off = Be / Ki (app)
Show invalidated / Hide invalidated = Érvénytelenek megjelenítése / elrejtése (app, typo "elretése")
Clone = Klónozás (app)

### Sync, remote, watch
Nightscout = Nightscout; NS = NS; NSClient = NSClient (app)
API secret = API secret (app nightscout_api_secret keeps English) (chosen 2026-11-28, best effort)
sync / synchronization = szinkronizálás (app); full sync = teljes szinkronizálás (app)
upload = feltöltés (app); download = letöltés (app); cloud = felhő (app)
master (device) = fő eszköz; master phone = fő telefon (chosen 2026-11-28, best effort)
client = kliens; AAPSClient = AAPSClient (chosen 2026-11-28, best effort)
follower = követő (chosen 2026-11-28, best effort)
caregiver = gondozó (chosen 2026-11-28, best effort)
remote control = távvezérlés; remote command = távoli parancs (chosen 2026-11-28, best effort)
SMS commands = SMS-parancsok; SMS command words stay English
phone = telefon (app); smartwatch / watch = óra / okosóra (app "Analóg óra")
watchface = számlap (app pref_lookInYourWatchfaceConfiguration, pref_moreWatchfaceSettings)
complication = komplikáció; tile = csempe (Wear OS word) (chosen 2026-11-28, best effort)
heart rate = pulzus; steps = lépések (chosen 2026-11-28, best effort)
uploader = feltöltő (app); rig = rig (app)

## Links to other wiki pages
Link text that names another page must use that page's Hungarian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## App inconsistencies (2026-11-28) and the choice made
- Insulin unit: approved "E" in units_short and most format strings, but insulin_unit_shortname and
  no_iob_u (both approved) use the Cyrillic letter "Е" (U+0415), and iob_0_00u keeps "0,00U".
  Choice: Latin E everywhere; fix the three strings. (fixed 2026-11-28)
- BG: "VC" (bg_label, ~20 strings) vs "SZG" (lowglucosesuspend "Alacsony SZG felfüggesztés") vs
  "Vércukor"/"Glükóz" in labels. Choice: VC in labels, vércukor in prose, glükóz for "glucose".
  (lowglucosesuspend fixed 2026-11-28)
- Temp basal: "átmeneti bázis" (~10) vs "ideiglenes bázis" (cancel_temp, uel_temp_basal_removed) vs
  English "TBR" left in ~12 combov2 strings vs short "ÁB" (medtronic). Choice: átmeneti bázis, short
  ÁB (same pattern as ÁC for temp target). (fixed 2026-11-28)
- Temp target: "átmeneti célérték" (temp_target, A) vs "átmeneti cél" (temptargetcompared) vs
  "ideiglenes célérték" (stoptemptarget - also typo "célérék", uel_tt_removed) vs "TT" in the widget
  strings ("Mozgás TT indítása"). Choice: átmeneti célérték, short ÁC. (fixed 2026-11-28)
- Basal rate: "bázisütem" (basal_long_label, A) vs "bázis ráta" (medtronic, no_valid_basal_rate,
  "Ráta"). Choice: bázisütem. (fixed 2026-11-28)
- TDD: "TND" (status_tdd, A) vs "TDD" (combov2, format_with_tdd, tdd_total). Choice: TDD. (fixed 2026-11-28)
- Delta: "Delta" (delta) vs "Különbség" (watch prefs pref_show_delta, A). Choice: Különbség (2026-11-28). (fixed 2026-11-28)
- Basal profile: "bázisprofil"/"Bázis profil" vs "bázisséma" (medtronic, for profile too).
  Choice: bázisprofil; bázisséma only for Medtronic "pattern".
- Reservoir: "tartály" (combov2, careportal) vs "patron" (combov2_error_1, combov2_error_10).
  Choice: tartály. (fixed 2026-11-28)
- Infusion set: "szerelék" (combov2_error_11) vs "infúziós készlet" (fill_warning). Choice: szerelék. (fixed 2026-11-28)
- Calibration: "Kalibrálás" (calibration) vs "Kalibráció" (calibration_sent). Choice: kalibrálás. (fixed 2026-11-28)
- Show basal rate on watch: "Bázis megjelenítése" vs "Bázisütem megjelenítése" (both A, two
  modules). Choice: bázisütem. (fixed 2026-11-28)
- Cancel: "Mégse" for the button (A); for actions "megszakítás" (bolus), "törlés" (medtronic TBR),
  "leállítás" (canceling_tbr_failed), "visszavonás" (combov2_cancelling_tbr), and cancel_temp
  "Ideiglenes bázis elvetve" (a status, wrong for a command). Choice: bólus megszakítása, átmeneti
  bázis leállítása. (fixed 2026-11-28)
- Buttons: verb stems "Bezár", "Megerősít", "Kilép", "Leállít", "Némít", "JÓVÁHAGY", "BEFEJEZ",
  "BÓLUS MEGSZAKÍT" vs nouns "Mentés", "Frissítés", "Folytatás", "Bejelentkezés". Choice: noun form.
  (fixed 2026-11-28)
- Address: magázás in ~10 strings vs tegezés in syncinfotext ("kihagyhatod", "tudod"). Choice:
  magázás. (fixed 2026-11-28)
- Spelling of compounds: "Profil váltás", "Kanül csere", "Bázis profil", "Pumpa állapot", "Fájl
  név". Choice: one word (profilváltás, kanülcsere, bázisprofil, pumpaállapot, fájlnév). (fixed 2026-11-28)
- None: "Semmi" (menu_none, tile_none, a11y_arrow_none) - "Nincs" is the usual Android word.
  Choice: Nincs. (fixed 2026-11-28; also noisycgm_nothing "Semmi" -> "Ne tegyen semmit")
- Hypo: app "Hypo" (English spelling) in the TT preset and "Hypo TT indítása". Choice: Hipó. (fixed 2026-11-28)
- Pump: "pumpa" everywhere, but "szivattyú" once (combov2_pairing_pump_requests_pin). Choice: pumpa. (fixed 2026-11-28)
- Decimal: comma in most strings, point in openapsama_min_5m_carb_impact_summary ("3.0", "8.0").
  Choice: comma. (fixed 2026-11-28)

### Typos and wrong meanings seen (for an app fix round)
- medtronic_cmd_bolus_could_not_be_delivered_no_insulin: "Bázis beadása" should be "Bólus beadása".
- nav_resetdb "Aadatbázisok"; hide_invalidated "elretése" (elrejtése); stoptemptarget "célérék";
  combov2_error_5 "Pótpuma", combov2_error_9 "Kölcsönpuma" (pumpa); combov2_pairing_failed_due_to_error
  "sikertelent"; combov2_bluetooth_not_supported "támogahtja"; cwf_comment_second_hand "Pásodperc";
  syncinfotext "célkitűéseket"; metadata_format_new "formátom"; virtual_pump_pump_def "Időttartam";
  rileylink_configured/connected_device_model "model" (modell); dpv_default_profile "DVP" (DPV);
  riley_link_show_battery_level drops "DiaLink". (all fixed 2026-11-28)
- action_preset_1..3 "Előre beállított 1" reads as an adjective without a noun. (fixed 2026-11-28: "1. előbeállítás")

## Decisions
- 2026-11-28: Formal address (magázás) without "Ön", because ~10 existing strings do it, only one
  uses tegezés, and Google's Hungarian Android UI is formal. A medical app also fits the formal tone.
- 2026-11-28: Insulin unit "E" (egység), not "U": the approved units_short and format strings use
  it, and Hungarian pump/pen manuals and clinics say "egység". E/ó for rate, g/E for IC.
- 2026-11-28: mmol/l and mg/dl with small l/dl, as Hungarian medical texts write them (no app string
  has the unit yet). Best effort.
- 2026-11-28: Buttons as nouns in -ás/-és ("Bezárás", "Megerősítés"), as Hungarian Android, plus
  the fixed "Mégse", "OK", "Tovább", "Vissza". Best effort; the app has both forms.
- 2026-11-28: "Loop" stays as the name of the AAPS loop and plugin (app status_loop, loop,
  "Loop engedélyezve"), while the modes keep the app's Hungarian "zárt hurok" / "nyílt hurok".
- 2026-11-28: Temp basal short label "ÁB" and temp target "ÁC" (app tt_label, medtronic), instead of
  the English TBR/TT, so both short forms follow one pattern. TBR stays only in the name
  "Átmeneti bázisütem (TBR)".
- 2026-11-28: "célkitűzés" for Objective and "célérték" for glucose target, so the reader can tell
  them apart.
- 2026-11-28: battery = "elem" for pump/RileyLink batteries (app) and "akkumulátor" for phone, watch
  and rig (app). Two words on purpose, they are different things in Hungarian.
- 2026-11-28: QuickWizard = Gyorskalkulátor and bolus wizard = bóluskalkulátor (one word family;
  "varázsló" only for the setup wizard). Best effort, no app string yet.
- 2026-11-28: patch pump = tapaszpumpa (the word Hungarian users and sellers use for Omnipod-like
  pumps). Best effort.
- 2026-11-28: scene = jelenet; running mode = működési mód; master = fő eszköz; client = kliens.
  Best effort, no app string yet.
- 2026-11-28: TDD kept English (more app strings use it than "TND").

## User decisions
(none yet)

## Added 2026-11-28 (app round 1)
Terms from the first app translation round (15 parts). Lines that differ from a line above replace
it (Manage, delta). All are best effort, not checked by a native speaker.

### Pump and patch
patch (EOPatch, Medtrum, Carelevo) = patch; suffixes directly: patchet, patchbe, patch cseréje
activate / deactivate patch = patch aktiválása / patch deaktiválása; deactivated = deaktiválva
Discard (button) = Elvetés; Discard patch = Patch elvetése; Discard Pod = Pod elvetése
Activate Pod / Deactivate Pod = Pod aktiválása / Pod deaktiválása; Attach Pod = Pod felhelyezése
Initialize Pod = Pod inicializálása; Insert cannula = Kanül behelyezése
Pod fault = Pod-hiba; Pod Status = Pod-állapot; Pod History = Pod-előzmények; Pod Hard End = Pod végső lejárata
Patch error = Patchhiba; Safety check = Biztonsági ellenőrzés; Self-diagnosis = önellenőrzés
needle insertion = tűbevezetés; indwelling needle = bent maradó tű; needle cap = tűvédő kupak
pump base (Medtrum, Equil) = pumpa alapegysége; base plate (Equil) = talplemez; Base fault = Alapegység hibája
operating life (patch) = üzemidő; expiration time = lejárati idő; grace period = türelmi idő
applicator = applikátor; fill port = inzulinbetöltő nyílás; vial = fiola; syringe / fill syringe = fecskendő / töltőfecskendő
alcohol swab = alkoholos törlő; plunger = dugattyú; push rod = tolórúd; purge air = levegő eltávolítása
tube (pump) = cső; tube change = csőcsere; needle change = tűcsere; tube pump = csöves pumpa
cartridge (Insight) = tartály; insulin change = inzulincsere; insulin shortage = inzulinhiány
delivery (insulin; suspend/resume delivery) = beadás / inzulinbeadás
Pause Insulin / Start Insulin (Carelevo) = Inzulinszünet / Inzulinbeadás indítása; Injection pause = beadási szünet
injection blocked = beadás blokkolva; emergency stop = vészleállítás; Paused = Szüneteltetve
square bolus = négyszögbólus; dual bolus = kettős bólus; multiwave bolus = többhullámú bólus
Combo Bolus = Kombinált bólus; Snack Bolus = Snackbólus; prime bolus = légtelenítő bólus; Prime amount = légtelenítési mennyiség
extended bolus short prefix (temp_basal_extended_bolus) = K (kiterjesztett), never E (E is the insulin unit)
basal schedule / basal program (Omnipod) = bázisprofil; Base basal (Equil) = Alap bázisütem
Rate (TBR, pump history "Rate:") = Ütem
TBR emulation = átmeneti bázis emuláció; Fake Suspended TBR (Omnipod) = látszólagos felfüggesztő átmeneti bázis
Basal correction = Báziskorrekció; Bolus speed = Bólussebesség; Insulin to go = Még beadandó inzulin
operating mode (Insight) = üzemmód; running mode (Equil) = működési mód; Ready (pump) = Üzemkész
recovery = helyreállítás; timeout = időtúllépés; loan time (Insight) = kölcsönzési idő
backup pump = pótpumpa; loan pump = kölcsönpumpa; pump log = pumpanapló; Pulse Log = Impulzusnapló
Pump battery = Pumpaelem; pump battery age = pumpaelem kora; Low Battery (patch) = Alacsony elemszint
Bolus block (Dana) = bólusblokk; check shaft (Dana) = Ellenőrizze a dugattyúrudat; Refill (Dana) = Újratöltés
Easy mode / EasyUI / Easy sleep (Dana) = Easy mód / EasyUI mód / Easy sleep mód (names kept)
Auto lock = Automatikus zárolás; Auto-Off = Automatikus kikapcsolás
reset (Diaconn system event) = újraindulás; Force Reset = Kényszerített alaphelyzetbe állítás
Bluetooth bonding = Bluetooth-kötés; Engineering mode = Mérnöki mód
pump limit = pumpakorlát; pump user interface = a pumpa kezelőfelülete
Pump integration for X = Pumpakapcsolat X pumpához
beep / test beep = sípolás / tesztsípolás
Mute / Vibrate only / Tone only (tone mode) = Néma / Csak rezgés / Csak hang
Reminder / Warning / Maintenance / Error (Insight codes) = Emlékeztető / Figyelmeztetés / Karbantartás / Hiba
pen (insulin) = inzulintoll / toll; IU = nemzetközi egység (NE)
Concentration U10..U500 = U10..U500 (kept)

### Site, sensor, body
site (infusion or CGM) = szúrási hely; Site Location = Szúrási hely; Site Rotation = Szúrási helyek váltogatása
sensor location = szenzor helye; warm-up (sensor) = bemelegedés
sensor / cannula / insulin age = szenzor kora / kanül kora / inzulin kora
threshold (warning / critical) = figyelmeztetési küszöb / kritikus küszöb
Upper Right Outer Arm / Back Arm = Jobb felkar, oldalt / Jobb felkar, hátul
Upper Right Outer / Front Abdomen = Has jobb felső része, oldalt / elöl
Upper Right Outer / Front Thigh = Jobb comb felső része, oldalt / elöl
Right Buttock = Jobb farizom; Right Lower Back = Derék jobb oldala
fingerstick entry = ujjbegyes mérés; slope / offset (calibration) = meredekség / eltolás; override = felülbírálás

### Screens, actions, menus
Manage (menu / sheet) = Kezelőpanel (chosen 2026-11-28, best effort; replaces "Kezelés panel" above, so it differs clearly from Kezelések = Treatments)
Confirm (button) = Megerősítés
Discard / Dismiss = Elvetés; Discard changes? = Elveti a módosításokat?
Undo = Visszavonás; Retry = Újra; Go back = Vissza; Deliver now = Beadás most
Execute (QuickWizard) = Végrehajtás; Applying… / Not applied / Partly applied = Végrehajtás… / Nincs végrehajtva / Részben végrehajtva
Grant (permission) = Engedélyezés; Pending = Függőben; Authorized = Hitelesítve
Start / Verify (objective buttons) = Indítás / Ellenőrzés
Expanded / Collapsed = Kibontva / Összecsukva; Read-only = Csak olvasható
QuickLaunch = Gyorsindítás; About = Névjegy; Appearance = Megjelenés
Calculator / Wizard (watch, QuickWizard mode) = Kalkulátor; short Calc = Kalk.
bolus advisor = bólustanácsadó; bolus reminder = bólusemlékeztető; eat reminder = étkezési emlékeztető; Time to eat = Ideje enni
Include BG / IOB / COB / trend (wizard) = VC / IOB / COB / trend figyelembevétele; subtotal = részösszeg
Scene N = N. jelenet; Scenes / Run scene / End scene = Jelenetek / Jelenet futtatása / Jelenet befejezése
follow-up scene = következő jelenet; Skip (scene) = Kihagyás
TT preset = ÁC-előbeállítás; TT Activity / Eating Soon / Hypo / Manual = ÁC Mozgás / ÁC Közeli étkezés / ÁC Hipó / ÁC Kézi
Until changed = Visszavonásig; Permanent (preset) = Állandó; Blank = Üres
Sick Day = Betegség; Pre-meal = Étkezés előtt; Bathing = Fürdés; Driving = Vezetés; Alcohol = Alkohol
Sleep = Alvás; Hot Weather = Meleg idő; Luteal Phase = Luteális fázis; Medical Procedure = Orvosi beavatkozás
rule (automation) = szabály; Preconditions / Prerequisites = Előfeltételek; Exclusive or = Kizáró vagy
is equal to / is greater than / is equal or greater than = egyenlő / nagyobb, mint / nagyobb vagy egyenlő, mint
Pick from map = Kiválasztás a térképen; Ignore 5m = Kihagyás 5 percre; Recent searches = Legutóbbi keresések
Last run / Last enact = Utolsó futás / Utolsó végrehajtás
Last hour / Last N hours / Last week = Elmúlt óra / Elmúlt N óra / Elmúlt hét
lesson (objective) = tanulság; Open exam = Vizsga megnyitása; Hint = Tipp; Reset (exam) = Visszaállítás
Accomplished: = Teljesítve:; Learning program = Tanulási program; What I've learned: = Amit megtanultam:
Safety = Biztonság; Troubleshooting = Hibaelhárítás; End User License Agreement = Végfelhasználói licencszerződés
Notification Reader = Értesítésolvasó; Notification Access = Értesítési hozzáférés
file / database management = fájlkezelés / adatbáziskezelés; profile store = profiltár; therapy event = terápiás esemény
user entries (UE) = egyéni bejegyzések; Insulin settings = Inzulinbeállítások
Insulin Concentration Management = Inzulinkoncentráció kezelése
Level N (protection) = N. szint; System default = Rendszer alapértelmezése; Units (glucose pref) = Mértékegység
patient type = beteg típusa; Patient age = beteg életkora; insulin resistant adult = inzulinrezisztens felnőtt
Raw TDD / Cleaned TDD = Nyers TDD / Tisztított TDD; cycle = ciklus; Cycle offset = Ciklus-eltolás
BG graph = VC-grafikon; graph = grafikon; Ambulatory Glucose Profile = Ambuláns glükózprofil; Glucose Pentagon = Glükózpentagon
very low / low / moderate / high / extremely high risk = nagyon alacsony / alacsony / mérsékelt / magas / rendkívül magas kockázat
BAS / TARG (profile editor) = BÁZ / CÉL; target low / high = Alsó / Felső; LOW / HIGH mark = ALSÓ határ / FELSŐ határ
Tuned (Autotune) = Hangolt; input profile = bemeneti profil; Sensitivity plugins = érzékenységi pluginok
e-carbs (label) = Elnyújtott szénhidrát (e-carbs); rescue carbs = mentő szénhidrát
CH (carb abbreviation) = SZH; Carb time (watch, short) = Szh. idő
exchange system / Bread Units = csererendszer / kenyéregységek
Super Micro Bolus = szupermikrobólus (SMB); SMB delivery ratio = SMB-beadási arány; weight (AutoISF) = súly
Unscented Kalman Filter = Unscented Kalman-szűrő; patched (app) = módosított (patched)
"limiting X to Y because of Z" = "X korlátozva Y értékre, oka: Z"
READSTATUS (max 10 chars) = ÁLLAPOT; STEP n. = n. LÉPÉS; %1$d. Objective = %1$d. célkitűzés
arrows = Fel, Jobbra fel, Jobbra, Jobbra le, Le, Balra le, Balra, Balra fel, Közép
DST (clock change) = óraátállítás; Daylight Saving time change = Óraátállítás (nyári időszámítás)

### Alarms and notifications
reminder = emlékeztető; expiration reminder / alert = lejárati emlékeztető / lejárati riasztás
Silence / Silence alarm / Silence Alerts = Némítás / Riasztás némítása / Riasztások némítása
beep (patch) = sípszó; volume-ramp mode = fokozódó hangerő mód; banner = szalag
stale data = elavult adatok; bolus snooze = bólusszundi
Do Not Disturb = Ne zavarjanak (mód) (Android name)
Alarms and reminders (Android permission) = Ébresztések és emlékeztetők

### Watch
Heart Rate = Pulzus; Steps count = Lépésszám
TempT (watch menu) = ÁC; xxx Requested = xxx kérve
Show Ago = Eltelt idő megjelenítése; Always On Mode = Mindig bekapcsolt mód
tile settings = csempe-beállítások; Tiles = Csempék
custom watchface = egyéni számlap; Complications watchface = Komplikációs számlap
ambient mode = környezeti mód; data source (complication) = adatforrás
Wear control = Vezérlés órával

### Sync, cloud, remote
delta = különbség; label Különbség; avg delta = átlagos különbség (replaces "delta = delta" above: 3 approved strings use Különbség, the only "Delta" string is not approved)
remote control = távvezérlés; Client control = Kliensvezérlés
Authorized clients = Engedélyezett kliensek; Add client = Kliens hozzáadása; Revoke access? = Visszavonja a hozzáférést?
pairing offer = párosítási ajánlat; Pair with master = Párosítás a fő eszközzel; 8-digit PIN = 8 jegyű PIN
role = szerepkör; Read-only / Meals / Caregiver / Admin (roles) = Csak olvasható / Étkezések / Gondozó / Admin
hardened mode = szigorított mód; Instance name = Példány neve; Nightscout token = Nightscout-token
Authenticator (OTP app) = hitelesítő alkalmazás (Authenticator); authenticator key = hitelesítő kulcs
One-Time Password = egyszer használatos jelszó (OTP); reply with code %s = válaszoljon ezzel a kóddal: %s
SMS Communicator = SMS-kommunikátor; External Companion Apps = külső kísérőalkalmazások
Cloud sync = Felhőszinkronizálás; cloud storage = felhőtárhely; cloud directory = felhőmappa; AAPS directory = AAPS-mappa
decrypt = visszafejtés; re-authenticate / authorization = újrahitelesítés / hitelesítés; access token = hozzáférési token
websockets = websocketek; cellular data = mobiladat
build (AAPS) = buildelés; keystore = kulcstár (keystore); signing key = aláírókulcs
Start fresh = Újrakezdés; Migrating … = … átalakítása

### Units and time
U/min = E/perc; mg/dL/U = mg/dl/E; mmol/L/U = mmol/l/E (mg/dl and mmol/l always lower case)
short units: minute p, second mp, hour ó, day n (7 n, 30 n), year év; min = perc
"%dm ago" = "%d perce"; "%ds ago" = "%d mp-e"; "%.1fh ago" = "%.1f órája"; N minutes / hours ago = N perce / N órája
a moment ago = az imént; "%s remaining" = "még %s"
Sun (weekday short) = Va
graph series short labels (PRED, DEV, ACT, -BGI, ABS, DEVSLOPE, HR, SENS%, VSENS, STEPS) = kept English

### To fix in app (consistency pass)
- Discard: use Elvetés, not Eldobás (also "Patch elvetése", not "Patch eldobása" / "a patch eldobása") (fixed 2026-11-28; "Dobja el / dobja ki" kept where it means throwing the used device away)
- Rate (TBR): use Ütem, not Ráta (also "bázisütem", not "bázis ráta") (fixed 2026-11-28)
- Confirm: use Megerősítés, not Megerősít / JÓVÁHAGY (fixed 2026-11-28; "jóváhagy" kept in prose)
- Delta: use Különbség, not Delta (string delta and new strings) (fixed 2026-11-28)
- Manage: use Kezelőpanel, not Kezelés panel / Kezelés (fixed 2026-11-28; "kezelése" kept where the verb "manage" is meant)
- Extended bolus prefix: use K, not E (temp_basal_extended_bolus) (fixed 2026-11-28; also tbr_type_flag_extended = K)
- Glucose units: use mg/dl and mmol/l, not mg/dL and mmol/L (fixed 2026-11-28; no string had the wrong form)
- site: use szúrási hely, not beszúrás helye / behelyezés helye / kanül helye (Site Location) (fixed 2026-11-28)
- Site rotation: use szúrási helyek váltogatása, not beszúrási helyek váltogatása (fixed 2026-11-28)
- pump base: use pumpa alapegysége, not pumpaalap (fixed 2026-11-28)
- follow-up scene: use következő jelenet, not követő jelenet (fixed 2026-11-28)
- Read-only (role): use Csak olvasható, not Csak olvasás (fixed 2026-11-28)
- keystore: use kulcstár, not keystore (bare English) (fixed 2026-11-28)
- Authenticator: use hitelesítő alkalmazás, not hitelesítő alone (fixed 2026-11-28; "hitelesítő kulcs" stays for the key)
- basal schedule: use bázisprofil, not bázisprogram (Omnipod) (fixed 2026-11-28)
- delivery: use beadás, not adagolás (fixed 2026-11-28; "adagolás", "túladagolás" kept where dosing/dosage is meant)
- Silence alarm: use némítás (Riasztás némítása), not elnémítás (fixed 2026-11-28)
- Patient age: use beteg életkora, not páciens-életkor (fixed 2026-11-28; also Patient / Patient name = Beteg / Beteg neve)
- patch suffixes: use patchet / patchbe, not patch-et / patch-be (fixed 2026-11-28; also Patchhiba)
- Deliver now: use Beadás most, not Add be most (fixed 2026-11-28; was already right)

### For a native speaker to check
- Wear OS and Android menu names: csempe / Csempék, Mindig bekapcsolt mód, környezeti mód
  (ambient), komplikáció, Ne zavarjanak, Ébresztések és emlékeztetők - must match the Hungarian
  Android / Wear OS UI exactly.
- Short units "n" (day, 7 n / 30 n) and "ó" (hour) in tight labels: is "n" understood? ("nap" may be
  needed.) Also "%d mp-e" for seconds ago.
- Graph short labels kept in English (PRED, DEV, ACT, -BGI, ABS, DEVSLOPE, HR, SENS%, VSENS, STEPS):
  keep or translate?
- CU (carb unit) / "csererendszer", "kenyéregységek": the right Hungarian words for carb counting
  units.
- Equil battery: elem or akkumulátor? The glossary says elem for replaceable pump batteries,
  akkumulátor for rechargeable ones; check which one the Equil is.
- Body site names (Jobb felkar, oldalt; Has jobb felső része; Jobb farizom; Derék jobb oldala): are
  they natural and short enough?
- Kezelőpanel for Manage: clear enough, and different enough from Kezelések?
- Elvetés for both Discard and Dismiss: fine, or should Dismiss be "Bezárás"?
- Snackbólus, Glükózpentagon, látszólagos felfüggesztő átmeneti bázis, Pod végső lejárata: natural?

## Added 2026-12-25

- Resistant +x% (chip) = Rezisztens +%1$d%%
- Sensitive −x% (chip) = Érzékeny −%1$d%%
- Ends (scene) = Befejeződik
- Ongoing (one-off scene, always has an end) = Folyamatban
- slow absorption = lassú felszívódás
- Liquor = Tömény ital
- Load target from = Célérték betöltése innen
- Status lights settings = Állapotjelzők beállításai
- Overview watchface = Áttekintés számlap
- Glucose circle (watch) = Glükózkör
- Insulin now (watch) = Inzulin most
- %1$s copy %2$d = %1$s másolata %2$d
