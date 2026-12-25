# Serbian (Latin script) glossary (AndroidAPS app + AndroidAPSdocs wiki, Crowdin language sr-CS)

Built 2026-11-28 from the sr-CS app strings on Crowdin (<WORK>/app_all.json: 2834 translated strings,
218 of them still equal to the English) and the approved strings in the repo (`values-sr-rCS`,
about 270 strings). Approved strings win over unapproved ones. Many unapproved strings are rough
(wrong meaning, English left in, Croatian forms): never copy one without checking it against its own
English.

**Note on choices:** where the app had no Serbian word, or used two words for one English term, a
choice was made here. Such lines are marked **(chosen 2026-11-28, best effort)**. They are not
checked by a native speaker yet and can be changed: change the line here first, then the app and
the wiki.

## Style
- **Latin script only** (latinica). Never Cyrillic, also not one letter: some strings had Cyrillic
  "е", "н", "о", "г" mixed into Latin words (see "Inconsistencies"). They look the same but break
  search and spell check.
- Standard Serbian, **ekavian** ("vreme", "mesto", "primena", "pre", "posle", "uvek", "cev").
  Never ijekavian or Croatian-only forms: "vrijeme", "primjena", "mjesto", "bit ćete" (Serbian:
  "bićete"), "postavke" (use "podešavanja"), "odabrati" (use "izabrati"), "spremiti" (use
  "sačuvati"), "obavijest" (use "obaveštenje"), "povijest" (use "istorija"), "točno" (use
  "tačno"), "razina" (use "nivo"), "tjedan" (use "nedelja"), "sinkronizacija" (use
  "sinhronizacija"), "inzulin" (use "insulin"), "izbornik" (use "meni").
- Serbian words, as the app does: "podešavanja" (128 strings vs "postavke" 9), "uređaj", "nalog"
  (account), "datoteka" (file), "istorija", "obaveštenje", "lozinka", "sačuvaj".
- Simple, short sentences, common words. Write for a school-level reader.
- Address the reader with **"vi"**, lowercase in running text ("Proverite", "Pritisnite",
  "vaš telefon"), as the app does (Proverite 27, Pritisnite 26). Never "ti" in sentences; the SMS
  summaries "odgovori sa kodom" (15 strings) are "ti" and should become "odgovorite kodom".
- Buttons, menu items, switches: short 2nd person singular imperative, as Serbian Android and the
  approved strings do: "Sačuvaj", "Otkaži", "Potvrdi", "Izaberi", "Obriši", "Zaustavi", "Izađi",
  "Pokušaj ponovo", "Prikaži …". Summaries, messages and the wiki: "vi".
- Questions: "Da li želite …?" (app 28 "Da li" vs 3 "Želite li").
- "Molimo" is in the app (12 strings), but do not add it to new text; a plain imperative is enough:
  "Ažurirajte aplikaciju", not "Molimo ažurirajte".
- Numbers: **decimal comma** (0,05 J/h; 1,5 sat). The app has 15 strings with a decimal point in
  prose ("1.5 sati", "0.01 J/h", "Podrazumevano 1.0") - fix them when touched. Numbers that the app
  formats at run time follow the phone locale.
- Percent without space: 20% (app 25 vs 0). In a formatted string `%%` stays `%%`.
- Quotes: „…“ (app 35 strings). Straight "…" only where the English string needs them as code.
- Units: mg/dL and mmol/L exactly as the app shows them (unit labels come from code).
  Insulin: **J** (jedinica; approved units_short = J), rate **J/h**, IC **g/J**. Time: h / sati,
  min / minuta, s / sekundi.
- Declension of names and abbreviations with a hyphen: AAPS-a, AAPS-u, Pod-a, Pod-u, Patch-a,
  SMB-a, TBR-a, ISF-a, COB-a, GUK-a, Nightscout-a, xDrip-a.
- Nouns are not capitalized inside a label: "Virtuelna pumpa", "Produženi bolus", not "Virtuelna
  Pumpa" (approved, wrong).
- Keep "AAPS" (never "AndroidAPS" unless the source says so).
- Stays English: AAPS, AAPSClient, Nightscout, NS, NSClient, Tidepool, xDrip+, BYODA, Open Humans,
  Careportal, Autosens, Autotune, SMB, UAM, IOB, COB, TBR, TT, ISF, IC, DIA, TDD, CGM, LGS, HbA1c,
  MaxIOB, DynamicISF (label "Dinamički ISF"), OpenAPS SMB/AMA, Oref0/Oref1, Superbolus, Bluetooth,
  firmware, PIN, SMS, Wear OS, Pod (Omnipod), Patch (EOPatch), RileyLink/OrangeLink/EmaLink, GitHub,
  Android Studio, AAPS Builder, Watchface (app keeps it).
- UI labels in the wiki: the app's Serbian string in bold, exactly as on screen. If a label is
  clearly wrong (Croatian form, "ti", wrong meaning, English left in), use correct Serbian and report
  it as APP bug.
- English-only tools (GitHub, Android Studio, AAPS Builder, pump displays, xDrip+ menus): English
  label in bold, a short Serbian explanation in brackets is fine.
- SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (EN = sr-CS). App label wins for UI words.

### Main screens and menus
- Overview = Pregled (chosen 2026-11-28, best effort; no app string yet)
- Treatments = Tretmani; treatment = tretman (app)
- Careportal = Careportal (app)
- Configuration / Config builder = Konfiguracija (chosen 2026-11-28, best effort; keeps it apart from "Podešavanja")
- Settings / Preferences = Podešavanja (app, 128)
- Objectives = Ciljevi (app); Objective N = Cilj N (app "%1$d. cilj", "Cilj %1$d nije započet")
- Targets (automation action category, temp target actions) = Privremeni ciljevi (chosen
  2026-11-28, so it differs from Objectives; fixed 2026-11-28)
- Automation = Automatizacija (app)
- Maintenance = Održavanje (app)
- Statistics = Statistika (app)
- History browser = Pregled istorije (app)
- Profile helper = Pomoćnik za profil (app)
- Menu = Meni (app)
- Manage = Upravljanje (chosen 2026-11-28, best effort)
- QuickLaunch toolbar = traka Brzo pokretanje (chosen 2026-11-28, best effort)
- user entry / user entries = korisnički unos / korisnički unosi (app)
- Export settings = Izvezi podešavanja (app); Import settings = Uvezi podešavanja (app)
- export / import = izvoz / uvoz (app)
- Reset databases = Resetuj baze podataka (chosen 2026-11-28; approved "Poništite baze podataka", see Inconsistencies)
- Export / Import databases = Izvoz / Uvoz baza podataka (app)
- master password = glavna lozinka (app); password = lozinka (app)
- log (noun) = log, logovi (app); Log … (switch, e.g. Log battery change) = Beleži … (app)
- file = datoteka (app, 10 vs "fajl" 4)
- backup = rezervna kopija (chosen 2026-11-28, best effort; app has "bekap" once)

### Buttons and common words
- OK = OK (app); Cancel = Otkaži (app); Save = Sačuvaj (app); Close = Zatvori (chosen 2026-11-28, best effort; app key still English)
- Next = Dalje (app 16 vs "Sledeće" 4); Back = Nazad; Done = Gotovo
- Confirm = Potvrdi (app); Refresh = Osveži (app); Retry = Pokušaj ponovo (app)
- Stop = Zaustavi (app); Exit = Izađi (app); Start = Pokreni (app 17); Start (objective) = Započni (app)
- Select = Izaberi (app); Set = Postavi (app); Apply = Primeni
- Delete = Obriši (app); Remove = Ukloni; Edit = Izmeni; Add = Dodaj (app)
- Reset = Resetuj (app 20)
- Yes / No = Da / Ne (app)
- Default = Podrazumevano (app); None = Ništa (app); none (no value) = nema
- Enable / Disable = Uključi / Isključi (app 14 / 22); enabled / disabled = uključeno / isključeno
- Activate / Deactivate = Aktiviraj / Deaktiviraj (app)
- error = greška (app); warning = upozorenje (app); result = rezultat (app)
- device = uređaj (app); account = nalog (chosen 2026-11-28, best effort)
- phone = telefon (app); smartphone = pametni telefon (app)
- watch = sat (app wear = Sat); smartwatch = pametni sat
- plugin = dodatak (app, approved "Dodatak je onemogućen")
- driver (pump) = drajver (app 9 vs "upravljački program" 2)

### Loop and modes
- loop = petlja (app 52 in prose); Loop (plugin, tab name) = Loop (approved label)
- closed loop = zatvorena petlja; open loop = otvorena petlja (see Inconsistencies)
- hybrid closed loop = hibridna zatvorena petlja
- Low Glucose Suspend (LGS) = Obustava pri niskoj glukozi (LGS) (chosen 2026-11-28, best effort; approved "Niska Glukoza Obustavi" is broken)
- running mode = režim rada (chosen 2026-11-28 from app "Režim rada" / "Radni režim")
- mode = režim (app 35)
- Suspend loop = Pauziraj petlju (app); Resume loop = Nastavi petlju (app); Disable loop = Isključi petlju (app)
- suspend (pump delivery) = pauzirati (app 40); suspended = pauzirano; Suspend (label) = Pauza (app)
- resume = nastaviti (app); Resume insulin delivery = Nastavi isporuku insulina (app)
- Disconnect pump = Isključi pumpu (app); Pump disconnected = Pumpa isključena (app)
- Reconnect pump = Ponovo poveži pumpu (app)
- simple mode = jednostavni režim (chosen 2026-11-28, best effort; app "Pojednostavi interfejs" for simplify UI)
- scene = scena (chosen 2026-11-28, best effort; no app string yet)
- master (device, role) = glavni uređaj (chosen 2026-11-28; one term for the role, also "Pair with
  master" = "Upari sa glavnim uređajem"); master phone / main phone = glavni telefon and master
  smartphone = glavni pametni telefon, only where the English says phone (fixed 2026-11-28)
- client = klijent (app); AAPSClient = AAPSClient
- follower = pratilac (app); caregiver = negovatelj (chosen 2026-11-28, best effort)
- remote control = daljinsko upravljanje (app)
- remote command = daljinska komanda (app); SMS commands = SMS komande (chosen 2026-11-28; app "SMS naredbi" once, "komanda" 2+)

### Algorithm
- SMB = SMB; Enable SMB = Uključi SMB; UAM = UAM
- unannounced meals = nenajavljeni obroci (app "neodjavljene" is wrong, report)
- Autosens = Autosens; Autotune = Autotune
- Dynamic ISF = Dinamički ISF (app)
- sensitivity = osetljivost (app); sensitivity detection = detekcija osetljivosti (app)
- weighted average = ponderisani prosek (app "ponderisano"; prose "težinski prosek" also OK once)
- deviation = odstupanje (app); delta = Delta (app); avg delta = prosečna delta (app)
- prediction lines = linije predviđanja (app); eventual BG = konačni GUK (chosen 2026-11-28, best effort)
- constraint = ograničenje (app); hard limits = dozvoljene granice (app "van dozvoljenih granica")
- limit (insulin) = limit (app "dnevni limit insulina") - in prose "ograničenje" is also fine
- max IOB = MaxIOB (app); max basal = maksimalni bazal
- algorithm = algoritam (app); request (loop) = zahtev (app)
- safety = bezbednost (app "bezbednosni limiti"); safe = bezbedan
- peak time = vreme vrhunca (app)

### Glucose, carbs, insulin
- BG / blood glucose = GUK (label, approved bg_label) / glukoza u krvi (long, app)
- BG value = vrednost GUK-a; BG source = izvor GUK-a (approved "GUK Izvor" - word order, see Inconsistencies)
- glucose = glukoza (app); glycemia = glikemija (only where the English says glycemia)
- target = cilj (app); target range = ciljni opseg (app "ciljanog opsega"); in range = u opsegu (app)
- time in range = vreme u opsegu
- low / high = nisko / visoko (app)
- hypo = hipo (app); hypoglycemia = hipoglikemija; hyperglycemia = hiperglikemija
- carbs = ugljeni hidrati (prose); label = Uglj. hidrati (approved); short = UH (app 13)
- eCarbs / extended carbs = eUH / produženi ugljeni hidrati (app)
- COB = COB; in prose aktivni ugljeni hidrati (COB) (approved pref_show_cob)
- IOB = IOB; in prose aktivni insulin (IOB) (approved pref_show_iob); Bolus IOB = Bolus IOB; Basal IOB = Bazalni IOB
- meal = obrok (app); meal bolus = bolus za obrok (app "Bolus za obrok uspešan")
- absorption = apsorpcija (app); carb absorption = apsorpcija ugljenih hidrata (app)
- insulin = insulin (app)
- ISF = ISF; Insulin Sensitivity Factor = faktor osetljivosti na insulin (app)
- IC / I:C = IC; Insulin to Carb ratio = odnos insulina i ugljenih hidrata (app "I:C odnos")
- DIA = DIA; Duration of Insulin Action = trajanje dejstva insulina (app)
- TDD = TDD; Total Daily Dose = ukupna dnevna doza (app "dnevnoj dozi insulina (TDD)")
- units (insulin) = jedinice (app); short J; U/h = J/h
- insulin concentration = koncentracija insulina
- calibration = kalibracija (app); fingerstick = merenje iz prsta (chosen 2026-11-28, best effort)
- smoothing = uglađivanje (app)
- sensor = senzor (app); CGM = CGM
- sensor change = promena senzora; sensor insert = postavljanje senzora (chosen 2026-11-28, best effort)
- sensor age = starost senzora (app)
- missed readings = propuštena očitavanja (app)
- heart rate = puls (app); steps = koraci (app)

### Bolus, basal, targets, profile
- bolus = bolus (app); boluses = bolusi
- basal = bazal (app prose; approved labels "Basal" are English copies)
- basal rate = bazalna stopa (app 29, approved "Prikaži bazalnu stopu")
- temp basal / TBR = privremeni bazal (TBR) (app 46); zero temp = privremeni bazal od 0%
- extended bolus = produženi bolus (app 33)
- Superbolus = Superbolus (app)
- correction bolus = korekcioni bolus (app)
- deliver = isporučiti (app); delivery = isporuka (app)
- temp target / TT = privremeni cilj (TT) (app 24)
- Eating soon = Uskoro jelo (app); Activity = Aktivnost (app); Hypo = Hipo (app)
- preset = šablon; template = šablon too (chosen 2026-11-28, best effort: both short labels, they do
  not meet on one screen; watch "Preset 1/2/3" = "Šablon 1/2/3", fixed 2026-11-28)
- profile = profil (app); local profile = lokalni profil (app)
- profile switch = promena profila (app label "Promena profila")
- Activate profile = Aktiviraj profil
- percentage = procenat (app); time shift = pomeraj vremena (app)
- wizard (bolus calculator, menu) = Kalkulator (approved menu_wizard)
- bolus wizard = kalkulator bolusa (app prose; one label "Čarobnjak za bolus", see Inconsistencies)
- QuickWizard = Brzi čarobnjak (approved quick_wizard_not_available)
- setup wizard = čarobnjak za podešavanje (app)

### Pump and devices
- pump = pumpa (app); insulin pump = insulinska pumpa (app); virtual pump = virtuelna pumpa (app)
- pod (Omnipod) = Pod (app; Pod-a, Pod-u)
- patch (EOPatch) = Patch (app; Patch-a); patch pump = patch pumpa (chosen 2026-11-28, best effort)
- reservoir = rezervoar (app 38)
- cannula = kanila (app); insert cannula = ubaciti kanilu (app "Ubacivanje kanile")
- infusion set = set za infuziju (app 3 vs "infuzioni set" 1)
- tube / tubing = cev (app)
- prime = punjenje (app 21 vs "primiranje" 10); to prime = napuniti; Prime/Fill = Punjenje
- fill (reservoir) = punjenje / napuniti (app)
- site change = promena mesta infuzije (app "promene mesta infuzije"); infusion site = mesto infuzije (app)
- insulin change = promena insulina (chosen 2026-11-28); reservoir change = promena rezervoara (app)
- battery = baterija (app); battery change = promena baterije (app); battery level = nivo baterije (app)
- syringe = špric (app); pen = pen (app)
- occlusion = okluzija (app)
- pair / pairing = upariti / uparivanje (app 32); Start pairing = Započni uparivanje (app)
- unpair = prekinuti uparivanje (app "Prekini uparivanje pumpe")
- connect = povezati (app); connected = Povezano (app); connection = veza (app)
- Bluetooth disconnect = prekid veze (app)
- scan = skeniranje (app)
- firmware = firmware (app); serial number = serijski broj (app)
- history (pump) = istorija (app); event = događaj (app)
- alarm = alarm (app); alert = upozorenje in prose, alarm for pump/Pod alerts (app); Alert (dialog
  title, `alert`) = Pažnja (chosen 2026-11-28, so it differs from Warning = Upozorenje; not
  "Obaveštenje", that is notification); urgent alarm = hitan alarm (chosen 2026-11-28, best effort)
- notification = obaveštenje (app)
- snooze = odložiti / odlaganje (app "odlaganje alarma"; button "Odloži", see Inconsistencies)
- mute = Utišaj (app)
- note = beleška (app "Beleške"); Note: (remark in text) = Napomena: (app)

### Automation
- trigger = okidač (app); condition = uslov (app); action = radnja (app 13 vs "akcija" 6)
- rule = pravilo (app)

### Sync, remote, watch
- Nightscout = Nightscout; API secret = API secret (app keeps English)
- access token = pristupni token (chosen 2026-11-28; app "Nightscout access token" still English)
- sync = sinhronizacija (app); upload = otpremiti / otpremanje (app 14); download = preuzeti (app)
- cloud = cloud (app, 5 strings)
- watchface = Watchface (approved "podešavanja watchface-a"; "brojčanik" in 4 unapproved strings)
- complication = komplikacija (app); tile = pločica (app)

## Links to other wiki pages
Link text that names another page must use that page's Serbian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Inconsistencies in the app (2026-11-28) and the choice made
- **Cyrillic letters in Latin text** (3 strings, must be fixed): `omnipod_dash_pod_activation_wizard_start_pod_activation_text`
  ("značе" with Cyrillic е), `danar_screen_timeout` ("uključеног" - Cyrillic е, н, о, г),
  `danar_backlight` ("uključенog"). No Cyrillic in the repo `values-sr-rCS` files. (fixed
  2026-11-28: no Cyrillic left on Crowdin)
- **Croatian / ijekavian forms**: "Postavke" in 9 strings (`exported`, `metadata_warning_*`,
  `metadata_urgent_different_version`, `preferences_export_canceled` - approved,
  `password_preferences_encrypt_prompt`); "Bit ćete upitani" (`password_preferences_encrypt_prompt`,
  Serbian "Bićete upitani"); "Primjenjuje" (`aps_only`, Serbian "Primenjuje"); "PRIMJE…" in
  `end_user_license_agreement_text`; "ODABRAN" (`no_aps_selected`, use "IZABRAN"); "Odgodi"
  (`snooze` button, use "Odloži"). Choice: Serbian ekavian forms everywhere. (fixed 2026-11-28)
- Insulin unit: approved units_short = "J" and many unapproved strings use "J", but
  `format_insulin_units`, `profile_ins_units_per_hour`, `insulin_unit_shortname` and approved
  `goingtodeliver` still show "U" / "U/h". Choice: J and J/h everywhere. (fixed 2026-11-28; only
  `danar_switchtouhmode` keeps "U/d" / "U/h", the names of the Dana pump modes on its screen)
- Loop: "petlja" (52) vs "Loop"/"loop" (24, also approved labels `loop`, `status_loop`,
  `configbuilder_loop`). Choice: petlja; "Loop" only as the name of the plugin/tab while the app
  label says so.
- Closed / open loop: "zatvorena / otvorena petlja" vs English "closed loop" / "Open Loop" in about 10
  strings (approved `closedloop` = "Closed Loop", `openloop` = "Open Loop"). Choice: zatvorena /
  otvorena petlja. (fixed 2026-11-28)
- Basal: approved labels `basal`, `basalrate`, `basal_label` = "Basal" (English) vs "bazal" in prose.
  Choice: bazal. Basal rate: "bazalna stopa" (approved) vs "bazalna doza" (approved
  `pref_show_basal_rate` in one file). Choice: bazalna stopa. (labels fixed 2026-11-28: `basal`,
  `basalrate`, `basal_label`, `basalpct`, `sms_basal`)
- Temp basal: "privremeni bazal" (46) vs "temp bazal" / "Temp Basal" (4). Choice: privremeni bazal.
  (fixed 2026-11-28)
- Profile switch: "promena profila" (7, label) vs "prebacivanje profila" (8, objectives prose).
  Choice: promena profila.
- Running mode: "Režim rada" vs "Radni režim" (both used for the label). Choice: režim rada.
- BG: "GUK" (approved bg_label) vs "BG" left in 33 strings vs "glikemija" (20) vs "glukoza u krvi".
  Choice: GUK (label) / glukoza u krvi (long); "glikemija" only for "glycemia".
- BG source: approved "GUK Izvor" (English word order). Choice: Izvor GUK-a. (fixed 2026-11-28)
- Settings: "Podešavanja" (128) vs "Postavke" (9). Choice: podešavanja.
- Enable / disable: "uključi / isključi" (14 / 22) vs "omogući / onemogući" (4 / few). Choice:
  uključi / isključi for switches; "onemogućen" may stay for a plugin that cannot be used.
- Suspend: "pauzirati" (40) vs "obustaviti" (3) vs approved LGS "Niska Glukoza Obustavi" (broken).
  Choice: pauzirati for loop and pump; "Obustava pri niskoj glukozi (LGS)" for the mode name.
- Prime: "punjenje" (21) vs "primiranje" / "primiran" (10); "Puni / ispuni" for Prime/Fill.
  Choice: punjenje.
- Infusion set: "set za infuziju" (3) vs "infuzioni set" (1). Choice: set za infuziju.
- Site change: "promena mesta infuzije" vs careportal "Promena mesta katetera" (2). Choice: mesto infuzije.
- Cannula insert: "ubacivanje / ubaciti" (4) vs "Umetni kanilu" (1). Choice: ubaciti.
- Wizard: approved menu "Kalkulator" vs "Čarobnjak za bolus" (1 label) vs "kalkulator bolusa"
  (prose); QuickWizard approved "brzi čarobnjak". Choice: Kalkulator / kalkulator bolusa / Brzi
  čarobnjak (approved). If the proofreader wants one family, "Brzi kalkulator" is the other option.
- Action: "radnja" (13) vs "akcija" (6). Choice: radnja.
- Plugin: "dodatak" (approved) vs "plugin-ovi" (7). Choice: dodatak.
- Next: "Dalje" (16) vs "Sledeće" (4) vs "Next" untranslated. Choice: Dalje.
- Start: "Pokreni" (17) vs "Započni" (3). Choice: Pokreni; "Započni" for objectives and "Započni
  uparivanje" (app).
- Reset: "Resetuj" (20) vs "Poništi" (11, also approved `nav_resetdb` "Poništite baze podataka",
  which is also "vi" form in a menu item). Choice: Resetuj; "Poništi" only for "undo/cancel".
  (`nav_resetdb` fixed 2026-11-28)
- Preset: approved watch `action_preset_N` = "Podešavanje N" (clashes with "settings"). Choice:
  šablon. (fixed 2026-11-28: "Šablon N")
- Watchface: "watchface" (approved, 2) vs "brojčanik" (4, unapproved). Choice: Watchface. (fixed
  2026-11-28)
- Address: "vi" in sentences, but 15 SMS summaries use "odgovori sa kodom" ("ti"). Choice: vi
  ("odgovorite kodom"). (fixed 2026-11-28)
- Decimal: comma (6) vs point (15). Choice: comma. (fixed 2026-11-28; points left only in
  firmware versions)
- Capitals inside labels: approved "Virtuelna Pumpa", "Produženi Bolus", "Veliki Brojevi",
  "GUK Izvor". Choice: lowercase after the first word. (fixed 2026-11-28)
- Wrong meanings seen while building this list (report as APP bugs when the string is worked on):
  "neodjavljene obroke" for unannounced meals (use "nenajavljene obroke"); "Napravite novi Patch
  insulinom" for "Fill a new Patch with insulin" (use "Napunite novi Patch insulinom");
  "Otkažali ste" (use "Otkazali ste"); "OBROK BOLUS" (use "BOLUS ZA OBROK"); `snooze` "Odgodi".
  (fixed 2026-11-28)

## Decisions
- 2026-11-28: Glossary created from the sr-CS app strings (best effort, no native speaker yet).
  Latin script only, ekavian, Serbian (not Croatian) words; "vi" in sentences, 2nd person singular
  imperative on buttons; decimal comma; insulin unit J.
- 2026-11-28: Where the approved app strings and the majority of unapproved strings disagree, the
  approved string wins for that label, unless it is broken (LGS, "GUK Izvor", "Poništite baze
  podataka", English copies such as "Basal" or "Closed Loop").
- 2026-11-28: petlja (not Loop), privremeni bazal, privremeni cilj, promena profila, pauzirati,
  punjenje, rezervoar, dodatak, radnja, Dalje, Resetuj - see "Inconsistencies" for the counts.
- 2026-11-28: master role = "glavni uređaj" everywhere (39 strings changed from "glavni telefon");
  "glavni telefon" only where the English says "master phone" or "main phone". (fixed 2026-11-28)
- 2026-11-28: client control action labels (`clientcontrol_action_*`) are nouns ("Isporuka bolusa",
  "Postavljanje privremenog cilja", "Aktiviranje scene %1$s", "Završavanje scene", "Ažuriranje
  podešavanja", "Promena podsetnika za jelo"). The pending templates put the label in quotes after
  "Radnja", so the sentence works for any label and any gender: "Radnja „%1$s“ nije izvršena." /
  "… je primenjena, ali neki delovi nisu mogli da se izvrše." / "… je poslata, ali potvrda nije
  stigla." (fixed 2026-11-28)
- 2026-11-28: Warning = Upozorenje; Alert as a dialog title = Pažnja (`alert`, `export_alert`
  "PAŽNJA"). "Obaveštenje" stays for notification. Pump and Pod alerts stay "alarm" (app). (fixed
  2026-11-28)
- 2026-11-28: Objectives = Ciljevi; automation category Targets = Privremeni ciljevi (it only holds
  the temp target actions). (fixed 2026-11-28)
- 2026-11-28: preset and template are both "šablon" (short, the two never meet on one screen).
  Watch fill presets "Šablon 1/2/3". (fixed 2026-11-28)
- 2026-11-28: Watchface stays "Watchface" (no "brojčanik" left).
- 2026-11-28: widget = vidžet (Android Serbian). (fixed 2026-11-28)
- 2026-11-28: Reset (event name in pump history) = Resetovanje (noun), not "Reset". (fixed 2026-11-28)

## Added 2026-11-28 (app round 1)
Terms from the round 1 parts and reviews. App labels as they are on Crowdin now.

### Pump commands and pump screens
- Get X (pump command) = Čitanje X (Get Pump Status = Čitanje statusa pumpe); Get Pod Status / Info =
  Preuzmi status Pod-a / Preuzmi informacije o Pod-u (Omnipod buttons)
- Set X (pump command) = Postavljanje X; Cancel X (pump command) = Otkazivanje X
- Force Reset = Prisilno resetovanje
- Fake Suspended TBR = lažni TBR za pauzu
- pump base (Medtrum) = baza pumpe
- Pod Hard End = Konačni kraj Pod-a
- Sequence Number (Pod) = Redni broj
- Silence alerts = Utišaj alarme; silencing = utišavanje; Silence (alarm button) = Utišaj
- Expiration reminder = podsetnik na istek
- Light / Vibrate / Beep / Silent (alarm setting) = Svetlo / Vibracija / Zvuk / Bez zvuka
- Discard (button, also Patch) = Odbaci; Discard changes? = Odbaciti izmene?; Discard Patch = Odbaci Patch
- Deactivate Patch = Deaktiviraj Patch; Safety Check = Bezbednosna provera
- Start Insulin (Carelevo) = Pokreni insulin; Suspend / Resume Infusion = Pauziraj infuziju / Nastavi infuziju
- applicator = aplikator; needle cap / safety cap = kapica igle / zaštitna kapica
- insert needle = ubaciti iglu; needle insertion = ubacivanje igle
- alcohol swab = tupfer sa alkoholom; vial = bočica; plunger = klip; fill port = otvor za punjenje; blister = blister
- Self-diagnosis = samodijagnostika; Auto-Off = Automatsko isključivanje
- Low Insulin = Nizak nivo insulina; Low Battery = Slaba baterija
- LGS Started / Ended = LGS je pokrenut / završen
- Bolus block (Dana) = blokada bolusa (Bolus block); Auto lock (Dana) = Automatsko zaključavanje;
  Easy mode (Dana) = Easy režim
- Refill (Dana history) = Punjenje rezervoara; Prime (Dana history) = Punjenje
- Prime amount = Količina za punjenje; Fill button N = Dugme za punjenje N
- Bluetooth bonding = Bluetooth vezivanje (bonding)
- pump screen (Omnipod tab) = ekran pumpe
- DST/Time zone detection = detekcija letnjeg računanja vremena/vremenske zone
- IU (international units, in prose) = IJ

### Overview, wizard, graph
- BG graph = Grafikon GUK-a; graph = grafikon
- Graph series short labels: PRED, ODST (DEV), AKT (ACT), PULS (HR), KORACI (STEPS); -BGI, ABS,
  DEVSLOPE, SENS%, VSENS kept
- Insulin activity (graph series) = Aktivnost insulina; Blood Glucose Impact = Uticaj na glukozu u
  krvi; Deviation slope = Nagib odstupanja
- bolus advisor = savetnik za bolus; bolus reminder = podsetnik za bolus
- eat reminder = podsetnik za jelo; Time to eat = Vreme je za jelo
- Calculation (wizard) = Proračun; Subtotal = Međuzbir
- e-carbs = eUH (label) / produženi ugljeni hidrati (prose); rescue carbs = ugljeni hidrati za
  lečenje niske glukoze
- Zero temp prediction = Predviđanje nultog bazala; zero temp basal (no % in text) = nulti
  privremeni bazal
- Ambulatory Glucose Profile (AGP) = Ambulatorni profil glukoze (AGP); Glucose Pentagon (CGP) =
  Glukozni pentagon (CGP)
- Raw TDD / Cleaned TDD = Sirovi TDD / Očišćeni TDD
- threshold = prag (warning threshold = prag upozorenja; critical threshold = kritični prag)
- stale data = zastareli podaci
- increment (button step) = korak
- N/A = N/D
- years short (y) = god.; sec = s

### Careportal, sensor, site
- Sensor Insert / Start / Stop = Postavljanje / Pokretanje / Zaustavljanje senzora
- fingerstick entry = merenje iz prsta; slope / offset (calibration) = nagib / pomak; warm-up
  (sensor) = zagrevanje
- site rotation = rotacija mesta; Site location = Lokacija mesta; Last site = Poslednje mesto
- insulin age = starost insulina
- Insulin nickname = Nadimak insulina; Peak (insulin) = Vrhunac
- Insulin settings (screen) = Podešavanja insulina; Insulin Concentration (feature) = Koncentracija insulina
- CU (concentration unit) = CU
- Pre-period = Predmenstrualni period; Cycle offset = Pomak ciklusa
- Feeling low / high = Osećaj niske / visoke glukoze; Falling asleep / Waking up = Uspavljivanje / Buđenje
- sick day = dan bolesti
- Patient age (setting) = tip pacijenta (app label "Tip pacijenta")
- weight (AutoISF) = težina; safety multiplier = bezbednosni množilac
- Change smoothing = Promeni uglađivanje

### Scenes
- Scene / Scenes = Scena / Scene; Run scene = Pokreni scenu; End scene = Završi scenu; scene
  activated = scena aktivirana
- follow-up / chained scene = naredna / povezana scena; Follow-up (label) = Nastavak; Skip = Preskoči
- Wellness (scene category) = Velnes

### Remote, client, sync
- Client control = Upravljanje sa klijenta
- Authorized clients = Ovlašćeni klijenti; Pair with master = Upari sa glavnim uređajem
- Unpair = Prekini uparivanje; Device unpaired = Uparivanje uređaja je prekinuto; pairing offer =
  ponuda za uparivanje
- Revoke access = Opozvati pristup
- client role: Read-only / Meals / Caregiver / Admin = Samo čitanje / Obroci / Negovatelj / Admin;
  Role = Uloga
- Hardened mode = Režim pojačane zaštite
- Instance name = Naziv instance
- NS announcement = NS objava
- Re-authenticate = Prijavi se ponovo; authorization = autorizacija; Logout = Odjava
- Cloud directory = Cloud folder; cloud storage = cloud skladište; storage = skladište
- directory / folder (also Google Drive folder) = direktorijum; subdirectory = poddirektorijum
- key store = skladište ključeva
- Decrypt = Dešifruj; decryption = dešifrovanje; encrypted = šifrovano
- crash report = izveštaj o padu aplikacije
- Project Member ID (Open Humans) = ID člana projekta
- Integration (test) servers = integracioni (test) serveri

### General UI
- About (nav) = O aplikaciji; Appearance = Izgled
- Reorder = Promeni redosled; Move earlier / Move later (carousel) = Pomeri ka početku / Pomeri ka kraju
- Expand / Collapse = Proširi / Skupi; Expanded / Collapsed (a11y state) = Prošireno / Skupljeno
- Clear (search field) = Očisti; Recent searches = Nedavne pretrage
- Undo = Opozovi; Read-only = Samo za čitanje
- Grant = Dozvoli; Permissions = Dozvole; Dismiss = Odbaci
- Start fresh = Počni iznova
- Tiles (wear settings) = Pločice; Tap action = Radnja na dodir
- Custom watchface = Prilagođeni watchface; Complications watchface = Watchface sa komplikacijama;
  watchfaces (plural) = Watchface-ovi; Complication N = Komplikacija N
- always-on / ambient = uvek uključeno / ambijentalni režim
- data source = izvor podataka
- Notification Reader = Čitač obaveštenja; Notification Access = Pristup obaveštenjima
- External Companion Apps = Spoljne prateće aplikacije
- Purge all data = Obriši sve podatke
- Do Not Disturb (Android mode) = „Ne uznemiravaj“ ("tokom režima „Ne uznemiravaj“")
- volume-ramp mode = režim postepenog pojačavanja zvuka
- Running mode requested = Režim rada zatražen
- exam (objectives) = ispit; Hint = Savet
- multiple of (minutes) = višekratnik od
- Profile preset = šablon profila; Temp Target Presets = Šabloni privremenog cilja

### To fix in app
- `multiwave_bolus` (Insight) is still "Multiwave bolus": needs the Serbian name that Accu-Chek uses.
- Omnipod Eros "Pulse Log" and "RileyLink Stats" (button, two preference titles, `Pročitaj Pulse
  log`) are English in all 5 strings, and the case differs ("Pulse log"). Translate together or keep
  together.
- Medtronic battery labels keep "(Simple view)" / "(Extended view)" / "(Power View)" in English;
  check whether that is the pump screen name before translating.
- `danar_switchtouhmode` keeps "U/d" / "U/h" (Dana pump mode names). Change to J only if the pump
  screen shows them so.
- Wizard family not yet one word: "Kalkulator" (menu) / "kalkulator bolusa" / "Brzi čarobnjak"
  (see Inconsistencies).
- `clientcontrol_action_cancel_temp_target` is also the content description of an icon button
  (temp target screen). The noun "Otkazivanje privremenog cilja" is fine for a screen reader, but a
  second string for the button would be cleaner (English source change).
- Plugin name "Loop" stays English in labels (`loop`, `status_loop`, `configbuilder_loop`,
  `loop_accept_nav_label`) while the prose says "petlja".

### For a native speaker to check
- "glavni uređaj" for master and "glavni telefon" for master/main phone (2026-11-28).
- Alert = "Pažnja" as a dialog title (2026-11-28).
- "šablon" for both preset and template (2026-11-28), also "Šablon 1/2/3" for the watch fill presets.
- The client control templates "Radnja „…“ nije izvršena." and the noun labels (2026-11-28).
- "Privremeni ciljevi" for the automation category (2026-11-28).
- "vidžet", "Resetovanje" in pump history, "hlebne jedinice" (Bread Units).
- Round 1 terms marked as unsure by the parts: "Konačni kraj Pod-a" (Pod Hard End), "lažni TBR za
  pauzu", "Velnes", "Predmenstrualni period" (Pre-period), "Easy režim", "Bluetooth vezivanje",
  "Režim pojačane zaštite" (Hardened mode), "Nastavak" (Follow-up), "Upravljanje sa klijenta".

## Added 2026-12-25

- Resistant +x% (chip) = Rezistentno +%1$d%%
- Sensitive −x% (chip) = Osetljivo −%1$d%%
- Ends (scene) = Završava se
- Ongoing (one-off scene, always has an end) = Privremena
- slow absorption = spora apsorpcija
- Liquor = Žestoko piće
- Load target from = Učitaj cilj iz šablona
- Status lights settings = Podešavanja statusnih lampica
- Overview watchface = Watchface Pregled
- Glucose circle (watch) = Krug glukoze
- Insulin now (watch) = Insulin sada
- %1$s copy %2$d = %1$s kopija %2$d
