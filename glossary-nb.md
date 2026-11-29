# Norwegian Bokmål glossary (AndroidAPSdocs + AndroidAPS, language nb)

Merged 2026-11-29 from two sources: the working glossary of the nb proofreader (decisions from 2026-11-01
to 2026-11-12, made while the whole wiki was translated and the app strings were reviewed) and the draft
built 2026-11-08 from the approved nb wiki text and the nb app strings, with the additions of 2026-11-28.
Where the two differed, the decision of the proofreader is kept.

In the notes, "user decision" means a decision of the nb proofreader. In the decisions log, a later entry
wins over an earlier one.

## Style
- Simple, clear, modern Bokmål: short sentences, common words (decision 2026-11-01).
- Address the reader with "du" (trykk, velg, telefonen din). No "De" form.
- Possessive mostly after the noun: "profilen din", "telefonen din", "innstillingene dine".
- Imperative for steps: "Trykk på ...", "Velg ...", "Åpne ...". "Trykk på" (489) is used for tap; "klikk"
  only for a computer/browser.
- Quotes: Norwegian angle quotes «...» (976 strings). Inner quotes are rare.
- Dash: en dash with spaces " – " where English has " — " or " - " in lists.
- UI labels: the app's nb string in bold, exactly as on screen (**Konfigurasjon**, **Administrer**,
  **Innstillinger**). Paths: **Administrer → Insulininnstillinger**, `&#062;` / `>` kept as in English.
- Labels of English-only tools (GitHub, xDrip+, Android Studio, AAPS Builder, Dexcom app, pump
  displays) stay English in bold, often with a short Norwegian explanation in brackets:
  **Troubleshooting** (feilsøking).
- Numbers: decimal comma (5,5 mmol/L; 0,55). Percent with space: "100 %".
- Units: mmol/L and mg/dL (capital L/dL; 57 vs 0 for mmol/l). Insulin: E (enheter), E/t for U/h,
  E/ml for IU/mL. Hours "t" (9 t), minutes "min".
- "f.eks." (66) and "for eksempel" (299) are both used; prefer "for eksempel" in running text.
- Links to English-only pages: add "(engelsk)" after the link.
- English terms kept: AAPS (never AndroidAPS unless the source says so), SMB (plural "SMB-er"), IOB, COB,
  ISF, DIA, UAM, Autosens, AutoISF, DynISF, CGM (plural "CGM-er"), Nightscout, NSClient(V3),
  AAPSClient, xDrip(+), Juggluco, BYODA, OpenAPS SMB/AMA, websockets, apk, plugin (en plugin, pluginen,
  plugins), backfill (in brackets after "utfylling av hull").
- Local abbreviations from the app: BS (for BG: "BS-kilde", "BS-verdi"), IK (for IC).
- Buttons: imperative or noun, as Norwegian Android apps do. Text quoted from the app keeps the app's own wording.
- If an app label looks clearly wrong, use correct Norwegian in the wiki and fix the app string on Crowdin too.
- Insulin units as the app: U = E, U/h = E/t. An insulin concentration keeps U (U100, U200).
- App words win over English names: BG = BS, QuickWizard = Hurtigknapp, QuickLaunch = Hurtigstart.
- "loop" stays "loop" (app: Lukket loop / Åpen loop). master = hovedenhet, client = klient, the same in app and
  wiki (decision 2026-11-01).
- SMS commands, JSON keys, anchors, code and image names stay unchanged.

## Terms (EN = nb). App label wins for UI words.
### Core therapy
- BG = BS (UI) / blodsukker (prose); glucose = glukose
- BG source = BS-kilde
- loop = loop (loopen, looping); open loop = Åpen loop; closed loop = Lukket loop; full closed loop = full lukket loop
- Low Glucose Suspend (LGS) = Stopp ved lavt BS
- running mode = kjøremodus
- bolus = bolus (bolusen, boluser)
- bolus wizard / calculator = boluskalkulator / Kalkulator (UI)
- QuickWizard = Hurtigknapp
- QuickLaunch = Hurtigstart
- extended bolus = forlenget bolus
- basal rate = basaldose (prose, 203 hits); "Basal" in graph labels
- temp basal / temporary basal = midlertidig basal
- zero-temp (one TBR of 0) = null midlertidig basal («zero-temp»); zero-temping = null-basal (zero-temping)
- temp target = Midlertidig mål
- target = målverdi / Mål (UI)
- carbs = Karbo (UI label) / karbohydrater (prose)
- carbs on board = Karbo ombord (UI), COB
- insulin on board = Aktivt insulin (IOB)
- IC (insulin to carb ratio) = IK
- ISF = ISF (Insulinsensitivitetsfaktor (ISF))
- DIA = DIA (insulinets virkningstid)
- peak = Topp (UI) / topp
- Load peak from = Last topp fra
- Insulin settings = Insulininnstillinger; Insulin nickname = Kallenavn for insulin
- concentration = konsentrasjon; insulin concentration = insulinkonsentrasjon
- profile = profil; profile switch = profilbytte; Local Profile = lokal profil
- sensitivity = sensitivitet; sensitivity detection = Sensitivitetsdeteksjon; Sensitivity change = Sensitivitetsendring
- deviations = Avvik; Blood Glucose Impact = BS-påvirkning (BGI)
- absorption = absorpsjon; Absorption settings = Absorpsjonsinnstillinger (app, fixed on Crowdin 2026-11-01)
- Absorption cutoff = Absorpsjonsgrense
- hypo = føling (medical: hypoglykemi); the app label keeps Hypo: Hypo Temp-Target = Hypo midlertidig mål (TT)
- Pregnant (patient type) = Gravid (app string on Crowdin; an older local values-nb-rNO says Graviditet)

### Screens and navigation (v4)
- Config Builder / Configuration = Konfigurasjon (Config Builder stays English when the old name is meant)
- menu (☰) = menyen (☰)
- main screen (AAPS) = hovedskjermen; home screen (Android, widgets) = startskjermen
- Overview = Oversikt
- Manage (sheet) = Administrer(-arket)
- bottom navigation = navigasjonslinjen nederst
- search bar = søkefeltet
- Open plugin = Åpne plugin
- Settings / Preferences = Innstillinger (gear icon = tannhjulikonet)
- Treatments = Behandlinger; Treatments history = Behandlingshistorikk
- Actions = Handlinger
- Automation = Automasjon
- Food = Mat
- Maintenance = Vedlikehold; Export settings = Eksporter innstillinger; Import settings = Importer innstillinger
- master password = hovedpassord
- Objectives = Opplæringsmål ("opplæringsmål 8")
- Setup Wizard = Oppsettveiviser
- History browser = Historikkleser
- Statistics = Statistikk
- Careportal = Helseportal
- Status lights = Statuslys
- Show notes in dialogs = Vis merknadsfelt i dialoger
- Bolus percentage = Bolusprosent
- Exit = Avslutt
- Smoothing = Utjevning; Calibration = Kalibrering; No calibration = Ingen kalibrering; Linear calibration = Lineær kalibrering
- Communication (v4 category) = Kommunikasjon; Synchronization (v3) = Synkronisering
- General = Generelt; Constraints = Begrensninger; Safety = Sikkerhet
- Wear = Klokke; smartwatch = smartklokke
- SMS Communicator = SMS-kommunikasjon; SMS commands = SMS-kommandoer
- Notification Reader = Varslingsleser
- Permissions Required = Tillatelser kreves; Notification Access = Tilgang til varsler; Grant = Tillat
- Random BG = Vilkårlig BS
- Virtual pump = Virtuell pumpe
- ACTIVE = AKTIV

### Alarms
- Mute for 5 minutes = Demp i 5 minutter; Silence alarm = Demp alarm; Silence and close = Demp og lukk
- Override Do Not Disturb mode = Overstyr ikke forstyrr-modus (Android mode itself: Ikke forstyrr)
- Gradually increase notification volume = Øk varselvolumet gradvis
- AAPS alarms (notification channel group) = AAPS-alarmer
- Sound = Lyd; volume = volum; vibration = vibrasjon

### Devices and remote
- pump = pumpe; pump driver = pumpedriver; pod = pod (podden); reservoir = reservoar; cannula = kanyle
- Suspend (Omnipod) = Pause; Resume = Gjenoppta
- sensor = sensor; transmitter = sender; sensor change = sensorbytte (Log sensor change = Logg sensorbytte)
- warm-up = oppvarming; fingerstick = fingerstikk(måling)
- pairing = sammenkobling (Pairing = Sammenkobler in app); pair = koble sammen; paired = sammenkoblet; unpair = opphev sammenkobling
- firmware = fastvare
- master (phone) = hovedenheten; client = klient
- remote control = fjernstyring; remote monitoring = fjernovervåking
- reporting server = rapporteringsserver; uploader = opplaster
- trusted BG data source = pålitelig BS-datakilde
- backfill = utfylling av hull (backfill) as a noun; fylle inn hull (backfill) as a verb
- offline (master) = frakoblet
- websockets = websockets ("Bruk websockets")
- companion app = hjelpeapp
- broadcast = kringkasting

### Build and technical
- browser build = nettleserbygg; build (noun) = bygget; repository = repositoryet
- workflow = arbeidsflyt
- App info (Android) = Appinfo; Force stop = Tvungen stopp; Allow restricted settings = Tillat begrensede innstillinger
- Allow notification access = Tillat tilgang til varsler
- read-only = skrivebeskyttet

### More UI and prose terms (app words win)
QuickLaunch = Hurtigstart (app: "Konfigurer Hurtigstart"; first mention on a page: **Hurtigstart** (QuickLaunch))
quick-action buttons = hurtigstartsknapper (app)
toolbar = verktøylinje
overview = oversikten (app: "i oversikten")
bottom navigation = navigasjonslinjen nederst
tap = trykk; long-press = trykk og hold
tooltip = verktøytips
overflow menu = menyen for flere knapper
gear = tannhjul
Bolus wizard = Boluskalkulator (app)
QuickWizard = Hurtigknapp (app); QuickWizards = Hurtigknapper
Scenes = Scener (app); scene = scene
Temp target / Temporary target = Midlertidig mål (app); plural Midlertidige mål
Temp Target Presets = Forhåndsinnstilte midlertidig mål (app label); preset = forhåndsinnstilling
Profile switch = Profilbytte (app)
Treatment = Behandling; Treatments = Behandlinger (app)
Care Portal = Helseportal (app)
Manage = Administrer (app)
Running mode = Kjøremodus (app)
Automation = Automasjon (app); automation rule = automasjonsregel
Authorized clients = Autoriserte klienter (app)
Insulin settings = Insulininnstillinger (app)
Carbs = Karbo (app label); in prose: karbohydrater
BG = BS (app); BG Source = BS-kilde (app)
Sensitivity detection = Sensitivitetsdeteksjon (app)
Smoothing = Utjevning (app)
Constraints = Begrensninger (app)
Communication = Kommunikasjon (app)
General = Generelt (app)
Calibration = Kalibrering (app)
Prime/Fill = Prime/fylling (app)
Pump Site Change = Bytte av pumpested (app); Pump Battery Change = Bytte pumpebatteri (app)
Sensor Insert = Sensorbytte (app); Site Rotation = Rotasjon av sted (app)
BG Check = BS-kontroll (app); Note = Merknad (app); Exercise = Trening (app); Question = Spørsmål (app); Announcement = Melding (app)
Configuration (Config Builder) = Konfigurasjon (app)
Preferences = Innstillinger (app)
plugin = plugin (app); plugins = plugins
master = hovedenhet (app: "Koble til hovedenhet", "Hovedenheten er frakoblet"); client = klient; paired = sammenkoblet
shortcut = snarvei
catalog = katalog
drag handle = dra-håndtak
Percentage = Prosent (app); Duration = Varighet (app)
Permanent = Permanent
backup/export = sikkerhetskopi/eksport
settings = innstillinger
confirmation = bekreftelse

## Links to other wiki pages
Link text that names another page must use that page's Norwegian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Page titles used in links
- SettingUpAaps/YourAapsProfile.md = Din AAPS-profil
- Getting-Started/CompatiblePumps.md = Kompatible pumper
- SettingUpAaps/CompletingTheObjectives.md = Opplæringsmålene
- CompatibleCgms/SmoothingBloodGlucoseData.md = Utjevning av blodsukkerdata
- GettingHelp/TroubleshootingNsClient.md = Feilsøking av NSClient
- What changed in AAPS v4 (anchor v4-changes) = Hva er endret i AAPS v4
- How to reset the master password? (FAQ) = Hvordan tilbakestiller jeg hovedpassordet?
- Master ↔ Client control = Hovedenhet ↔ klientstyring
- How can I donate? = Hvordan kan jeg gi penger?

## Decisions log (nb proofreader, 2026-11-01 to 2026-11-12)
A later entry wins over an earlier one. Lines "key: text (was ...)" are app strings fixed on Crowdin; a local
values-nb-rNO can be older.

### Decided in batch 1 (2026-11-01). Full per-page lists: <WORK>/*.terms.txt
remote control (prose) = fjernstyring; the app label "Remote control" = Fjernkontroll (quote it only as a label)
Objectives = Opplæringsmål (app); objective 9 = opplæringsmål 9
basal rate = basaldose; basal rates = basaldoser; basal (label) = Basal
carb ratio / I:C / IC / ICR = IK (app label); first mention: insulin-til-karbohydratforhold (IK) (app wording, user decision 2026-11-01)
ISF = insulinsensitivitetsfaktor (ISF) (app label; user decision 2026-11-01, never insulinfølsomhetsfaktor); DIA = insulinets virkningstid (DIA) (app label, never virketid); IOB = aktivt insulin (IOB); COB = COB (aktive karbohydrater)
SMB = supermikrobolus (SMB) first mention, then SMB; plural SMB-er; UAM = ikke-varslede måltider (UAM)
temp basal / TBR = midlertidig basal (app); extended bolus = forlenget bolus (app); eCarbs = eKarbo (app); extended carbs = forlengede karbohydrater
profile switch = profilbytte (app); Profile Percentage = profilprosent; Time shift = tidsforskyving (app)
Clone = Dupliser (app button); Reuse = Gjenbruk (app)
preset = forhåndsinnstilling; built-in/custom = innebygd/egendefinert; card = kort; carousel = karusell; chip = brikke; bottom sheet = ark nederst; toggle = bryter; checkbox = avkrysningsboks; banner = banner; drawer menu = sidemenyen
Treatments sheet = arket Behandlinger; Manage sheet = Administrer-arket; Treatments history = Behandlingshistorikk (app)
trigger = utløser; condition = betingelse; automation rule = automasjonsregel; Automations (prose) = automasjoner
scene terms: End Scene = Avslutt scene; Skip to = Hopp over til; follow-up scene = oppfølgingsscene; template = mal (app)
Wear OS: tile = flis; smartwatch = smartklokke; watchface = urskive; complication = komplikasjon; Wear plugin = Klokke (app); companion app = hjelpeapp (app: Eksterne hjelpeapper); standalone = frittstående; following only = bare følging; display only = bare visning; broadcast = kringkasting
widget = widget (plural widgeter); home screen = startskjermen; opacity = gjennomsiktighet (app)
smoothing = utjevning (app); Notification Reader = Varslingsleser (app); low-glucose suspend = stopp ved lavt BS (app); virtual pump = virtuell pumpe (app)
looping = looping; to loop = å loope; looper = looper; open loop = åpen loop; hybrid/full closed loop = hybrid/full lukket loop; AID = automatisk insulintilførsel (AID); OS-AID kept
hypo = føling (medical: hypoglykemi); time in range (TIR) = tid i målområdet; transmitter = sender; readings = målinger; trend arrow = trendpil
clinician = behandler; clinical/diabetes team = behandlingsteam/diabetesteam; healthcare professionals = helsepersonell; caregiver = omsorgsperson; follower = følger; remote monitoring = fjernovervåking
build terms: browser build = nettleserbygg; Android Studio build = Android Studio-bygg; command-line build = kommandolinjebygg; keystore = keystore-fil; fork = fork; master branch = master-grenen; dev = dev; reporting server = rapporteringsserver; release notes = versjonsnotater
pump terms: tubed pump = slangepumpe; patch pump = patch-pumpe; infusion set = infusjonssett; reservoir = reservoar; cannula = kanyle; RileyLink compatible device = RileyLink-kompatibel enhet
Android/Samsung menus (unverified): Om telefonen, Programvareinformasjon, Delenummer (build number), Utvikleralternativer, Automatisk systemoppdatering; Windows: Skjermleser (Narrator), Hjelpemiddelsenter (Ease of Access Centre), Kontrollpanel
weekday letters = M,T,O,T,F,L,S; times = kl. 08:00 (24-hour clock)

### App labels fixed on Crowdin (2026-11-01, approved by the user; local values-nb-rNO is older)
quick_wizard_mode_wizard: Wizard = Kalkulator (was Hurtigknapp)
confirm_clone_profile: Dupliser profil «%1$s»? (was Klon profil)
scene_activate: Aktiver (was Aktivere)
scene_desc: Forhåndsinnstillinger for situasjoner – utfør flere handlinger på en gang
widget_configuration: Widget-konfigurasjon
autotune_profile_name: Autotune-profil %1$s

### Decided in batch 2 (2026-11-01)
Simple mode = Enkelmodus (app); hardened mode = herdet modus
Setup Wizard = Oppsettveiviser (app); page title: Oppsettveiviseren i AAPS
Low Glucose Suspend (LGS) = Stopp ved lavt BS (app), LGS in brackets; zero-temp = null midlertidig basal («zero-temp»)
Disconnect pump = Koble fra pumpen (app); Reconnect pump = Koble til pumpen på nytt (app); Suspend loop = Pause loop; Resume = Gjenoppta; Disable loop = Deaktiver loop (app)
Dynamic ISF = Dynamisk ISF (app), DynISF short; Autosens = Autosens; "Autosens in algorithm" = Algoritmens sensitivitet (app); AutoISF = AutoISF (app)
main screen = hovedskjermen; status row = statusraden; main graph = hovedgrafen; extra graphs = ekstra grafer; prediction lines = prediksjonslinjer; deviation bars = avviksstolper; pills = statusbokser; chevron = pilen; notification badge = varslingsboble
eventual BG = forventet BS (eventual BG) on first mention
Peak = Topp (app); zero-temping = null-basal (zero-temping); access token = tilgangstoken (app); patched app = modifisert app
set change = settbytte; cartridge = ampulle; prime = prime (app: Prime/fylling); Site Rotation = Rotasjon av sted (app); leakage/occlusion/tunneling = lekkasje/okklusjon/tunnelering
timezone change = tidssonebytte; DST = sommertid (DST); home time = hjemmetid
global search = globalt søk; greyed out = nedtonet; Preference category = Innstillingskategori
Grant = Tillat; Permissions Required = Tillatelser kreves; Set = Angi; NEXT/FINISH (wizard buttons) = NESTE/AVSLUTT
Heart rate = Puls (app); Steps = Skritt (app)
Patient age: Child/Teenager/Adult/Insulin resistant adult/Pregnant = Barn/Tenåring/Voksen/Insulinresistent voksen/Gravid
Android system labels are best guesses (Automatisk dato og klokkeslett, Angi automatisk, Tidssone, BRUK DENNE MAPPEN, Se alle apper, Vis system, Ubegrenset, Appens batteribruk, Tillat bakgrunnsbruk); Tidepool web labels stay English in «»
login: Logg inn (was Login)
permission_battery_title: Batterioptimalisering (was Batterioptimisering)
bolus_constraint_applied_warn: Bolusbegrensning brukt: %1$.2f E til %2$.2f E
wrong_pump_data: Data kommer fra en annen pumpe. Bytt pumpedriver for å nullstille pumpens tilstand.
absorption_settings_title: Absorpsjonsinnstillinger (was Absorberingsinnstillinger)
dyn_isf_adjust_title: DynamiskISF-justeringsfaktor % (was Dynamisk ISF justeringsfaktor %)

### Decided in batch 3 (2026-11-01)
web installer = AAPS web-installer (page title); Android developer verification = Android-utviklerverifisering; verified/unverified developer = verifisert/uverifisert utvikler; sideloading = installeres fra en APK-fil («sideloading»)
GitHub: fork = fork; repository = repository (user decision 2026-11-01; "repositoryet ditt", never repositorium); secret = hemmelighet (first mention: GitHub-hemmelighet (secret)); workflow = arbeidsflyt (workflow names stay English); artifact = artefakt; build = bygg (byggesiden, byggeloggen); signing key = signeringsnøkkel; key alias = nøkkelalias; key password = nøkkelpassord
Step N = steg N; Option 1/2 = alternativ 1/2; tab = fane; computer = datamaskin; USB debugging = USB-feilsøking; wireless debugging = trådløs feilsøking
Android Studio / Git / GitHub / Google Drive / Chrome labels stay English in bold with a Norwegian hint in brackets; Android system dialogs in Norwegian are best guesses (Tillate USB-feilsøking?, Installer likevel, Tillat fra denne kilden, Apper fra uverifiserte utviklere)
Treatment safety = Behandlingssikkerhet; Default temp targets = Standard midlertidige mål; Maintenance settings = Vedlikeholdsinnstillinger; AAPS directory = AAPS-mappe (app); cloud directory = skymappe (app); stale data = gamle data; uploader = opplaster; BT Watchdog = Bluetooth-overvåker (app)
BG target = BS-mål; target range = målområde; Profile helper = Profilhjelper; Comparation tab = Sammenligning (app); bread unit (BU) = brødenhet (BU); Full sync = Full synkronisering (app)
Objectives page: Verify = Kontroller (app); Hint = Hint; "Completed, well done!" = Fullført, bra jobba! (app); settings file = innstillingsfil; multiple-choice exam = flervalgsprøve
pref_title_app_color_scheme: Fargevalg for appen (was App fargevalg)
pref_title_bg_source_create_sensor_change: Logg sensorbytte (was Logg sensorskifte)
not_completed_yet: Enda ikke fullført
available_profile: Tilgjengelig profil (was Tilgjengelige profiler)
(objectives_hint "(kontroller alle riktige svar)" left as is: user said skip)

### Decided in batch 4 (2026-11-01, pump pages)
pod = pod (podden/pods/podene in prose); app labels keep "Pod" (Aktiver Pod, Deaktiver Pod, Forkast Pod); pod activation = pod-aktivering; pod change = pod-bytte; pod fault = pod-feil; pod session = pod-økt; occlusion = okklusjon; cannula insertion = kanyleinnføring; prime = prime/priming; needle cap = kanylehette; fill syringe = fyllesprøyte; screaming pod = pod med vedvarende alarm («screaming pod»); grace period = ekstraperiode
patch (Medtrum/EOPatch/CareLevo) = patch (patchen); patch pump = patch-pumpe; tubeless = slangeløs; cartridge = ampulle; reservoir = reservoar; firmware = fastvare (app Omnipod: Firmwareversjon)
pairing = sammenkobling / sammenkoblet / koble sammen (app majority: sammenkoblings-PIN, Koble til); unpair = oppheve sammenkoblingen (app: Opphev paring on Medtrum). The Combo page says "paring": unify in the final pass.
RileyLink compatible device = RileyLink-kompatibel enhet; RileyLink stats = RileyLink-statistikk; Tune Up = enhetssøk (tune-up); Wake and Tune Up = Oppstart og enhetssøk (app)
alert/warning/error = varsel/advarsel/feil; dismiss = kvittere (an alarm); suspend (pump) = pause / pauset; resume = gjenoppta; boots = starter opp; beeps = pip, piper
pump display menu texts stay English as shown on the pump, with a Norwegian hint in brackets; manufacturer app texts likewise
Standard help block: "Before requesting help, please:" = Før du ber om hjelp, bør du: / Lese / Spørre / Rapportere en feil; contents directive title = Innhold; "Older screenshot" = Eldre skjermbilde

### Decided in batch 5 (2026-11-01, CGM, wear, phones)
sensor = sensor; transmitter = sender; bridge (NFC to Bluetooth) = sender / NFC-til-Bluetooth-sender; receiver (Dexcom) = mottaker; reader (Libre) = leser; readings = målinger; raw values = råverdier; calibration = kalibrering; smoothing = utjevning; patched app = modifisert app («patched app» first mention); local broadcast = lokal kringkasting; backfill = fylle inn hull; companion app = hjelpeapp (xDrip label "Companion App" stays English); native algorithm = innebygd algoritme; sensor session = sensorøkt; sensor code = sensorkode; warmup = oppvarming; pre-soak = forhåndsbløtlegging; force stop = tvangsstoppe (Android label best guess: Tvungen stopp); bonding = binding (bonding), distinct from pairing = sammenkobling; outliers = avvikende målinger; noise = støy; N.A. = Ikke aktuelt
vendor/manufacturer app = produsentens app; xDrip/Juggluco/LibreLink/Dexcom app menu texts stay English with a Norwegian hint
Wear OS: complication slot = komplikasjonsplass; watch face editor = redigeringsverktøyet for urskiver; legacy/classic watchfaces = gamle/klassiske urskiver; exchange site = utvekslingssiden; pairing code = sammenkoblingskode; Wi-Fi tethering = Wi-Fi-deling; watch app / phone app = klokkeappen / telefonappen; Play Store = Play-butikken; "AAPS (Custom)" watchface = AAPS(Tilpasset) (app label today; may become Egendefinert); Easy Fire Tools stays English
Dana/Diaconn/Equil: Pair button = Koble sammen (app pump_pair); Unpair = Opphev paring (app); basal/bolus step = basaltrinn/bolustrinn; pump display menus stay English in «» with a hint
phones: looper phone = looper-telefon; DIY apps = DIY-apper; unrestricted = ubegrenset; EMUI/Unihertz menu labels are best guesses
Batch 4+5 pump/CGM/wear fixes (2026-11-01, approved by the user): 81 pump driver strings (app_fixes_batch4.json: compound words, typos, EOPatch alarm titles, Omnipod alert wording, Combo/Insight/Medtrum/CareLevo wording) and 15 more (app_fixes_batch5.json): UKF_name = Unscented Kalman-filter; label_watchface_custom = AAPS(Egendefinert) (wiki pages that say AAPS(Tilpasset) must follow: WearOsSmartwatch); wear_control_not_enabled = Styring fra klokke er deaktivert; Dana basal_bolus_step = Basal-/bolustrinn; pairing_successful = Sammenkoblingen er vellykket!; Diaconn/Equil labels; equil_title_attach = Fest pumpen; core pairing = Sammenkobling.

### Decided in batch 6 (2026-11-01, remote features, FCL)
pair/paired (prose) = pare/paret; pairing (noun, prose) = sammenkobling; client Pair button = Koble til (app); Unpair = Koble fra (app); Pair with master = Koble til hovedenhet (app); pairing secret = paringshemmelighet (app); admin token = admin-token; token = token; API secret = API-nøkkel (API secret); roles = Kun lesing / Måltider / Omsorgsperson / Administrator (app); Hardened mode = herdet modus; revoke = fjerne tilgangen; replay = gjentatte kommandoer
follower = følger; follower phone = følgertelefon; follower app = følgerapp; AAPS phone = AAPS-telefonen; caregiver phone = omsorgspersonens telefon; remote bolus = fjernbolus; authenticator app = autentiseringsapp; one-time password = engangspassord; two-factor authentication = tofaktorautentisering; emergency plan = beredskapsplan; snooze = utsette / slumre (app: AAPS slumre-varsel)
SMS commands and syntax stay English exactly; quoted app replies use the app's nb strings
FCL = full lukket loop (FCL); HCL = hybrid lukket loop; EBG = effekt på blodsukkeret («EBG»); IOB threshold = IOB-terskel; boosted SMBs = forsterkede SMB-er; pre-bolus = forhåndsbolus; rescue carbs = redningskarbohydrater; compression lows = falske lave verdier på grunn av trykk på sensoren («compression lows»)
Git: dev branch = dev-grenen / utviklingsgrenen; master branch = master-grenen; PR = PR; commit = commit; merge = merge; cherry-pick = velge ut en enkelt commit (cherry-pick); commit hash = commit-hash; feature branch unchanged
eat reminder = spisepåminnelse; tile place = plass; Add tile (Wear OS) = Legg til flis (guess); App shortcut = Appsnarvei (guess); night mode = nattmodus; burn-in = innbrenning
Batch 6+7 fixes (2026-11-01, approved): smscommunicator_otp_step1_install_header = 1. Installer en autentiseringsapp; SMS-fjerntjenesten (both strings); wear_control_disabled = Styr fra klokke er slått av i Klokke-innstillingene på telefonen.; client pairing unified to "sammenkobling/sammenkoblet" (pair_with_master_error_secret_store, insulin_external_update_message, secrets_not_protected, import_replace_pump_settings_summary); pump_unpair = Opphev sammenkobling; pump_unpair_confirm_title = Fjerne sammenkoblingen med pumpen?; pump_paired = Pumpe er sammenkoblet; hardened_mode_info says Enkelmodus. The buttons "Koble til hovedenhet" / "Koble fra" stay.
Batch 8 fixes (2026-11-01, approved): insulin_concentration = U%1$d (was E%1$d: the app showed E200); pref_summary_insulin_concentration (U50, U200 osv.); import_btn = Importer; cgp_title = Glukosepentagon (CGP) – 14 dager; today = I dag (two modules); bg_doubled_lgs = LGS-modus på grunn av doble verdier fra BS-kilden; Autotune: Bruk IK/ISF med døgnvariasjon, IK-verdier, Oppdatere profilen %1$s med Autotune-profilen?, Tilbakestille profilen %1$s til inngangsprofilen?, Feil i inndata ..., Feil under siste Autotune-kjøring, Autotune kjørt og profilen byttet automatisk, ikke-varslede måltider (UAM) som basalinsulinbehov.
Batch 9 fixes (2026-11-01, approved): Open Humans project_member_id = Prosjektmedlems-ID: %1$s; uploading_to_open_humans says AAPS; temporary_basal_rates = Midlertidige basaldoser; wear pref_switch_external = Bytt eksterne data i urskiven; default_custom_watchface_comment = ... trykke på knappen EKSPORTER MAL ...

### Restore after an English fix (2026-11-01, commit 078982c1 in AndroidAPS)
When Milos fixes English app strings, Crowdin drops their nb translations. 106 restored with
`app_fixes_restore.json` (built by `build_restore_fixes.js` from `missing_after_en_fix.js`): cosmetic English
changes reuse the old Norwegian; wording changes were adjusted. Decided: "from the Omnipod tab" / "Omnipod-fanen"
/ "Omnipod-menyen" = "på pumpeskjermen" (the screen is Administrer -> Pumpe, same for every pump).
pref_matching_divider: Matchende skillelinje (was Matchende avdeler, 2026-11-02)
app_check round (2026-11-02): temp_basal_percent = MIDL. BASAL %1$d%% %2$d min (showed E/t for a percent TBR); alert_w36_description without the extra line break; other_medication_text rewritten (DKA sentence had the opposite meaning); combov2_steps_if_no_connection_during_pairing rewritten with sammenkobling; wizard_trend_detail = Trend 15 min (%1$s %2$s).
Wear review (2026-11-02): request = Forespørsel (user: we ask the phone, it answers, we confirm; NOT "Send"); action_timeshift_hours stays "Tidsforskyv\n[timer]" (no room on the watch); complication "Mål/TT" stays. 31 other wear fixes applied (ravgul, Sist kjørt, OpenAPS-årsak, COB-ikon/IOB-ikon, Alltid på-modus, ...).
Review round 2 (2026-11-02, user approved): core/ui + core/keys, 209 fixes. Decisions: Variable ISF/sensitivity = variabel ISF / variabel sensitivitet (Dynamisk ISF is only the plugin name); "utdaterte data" stays (app word, replaces glossary "gamle data"); CGM may be "sensor" in app labels; site location = Stedplassering (STEDPLASSERING in the user-entry log); default values in summaries use decimal comma.
Review round 3 (2026-11-02, 602 fixes applied): Dana pump modes keep the pump's own names: Easy-modus, Easy sleep-modus, EasyUI-modus (never "Enkel modus": clashes with AAPS Enkelmodus); xDrip+ HAS Norwegian menus, so menu names in xDrip+ instructions stay Norwegian (xdrip_local_broadcasts_summary left as is); pod in prose = podden; recalculated_data_used = Omregnede data brukes (short status line); patch = patch/patchen (never plaster); pairing = sammenkobling, unpair = opphev sammenkobling; occlusion = okklusjon; firmware = fastvare; Site Change = Bytte av pumpested; Tune Up = enhetssøk; token = tokenet (neuter), admin-token; Authenticator = autentiseringsapp; sensor session = sensorøkt; cancel = avbrutt; suspend = pause/pauset; change (patch) = Bytt; alert = varsel; AAPS (not AndroidAPS) where the English says AAPS.
Follow-up round (2026-11-02, 46 applied): TBR = midlertidig basal in messages and Omnipod command names (exceptions: Insight feature "TBR-emulering", UPPERCASE log codes, "Motta TBR/EB fra NS"); safety check = sikkerhetskontroll; pod status = Pod-status (label) / pod-statusen (prose), like pod-aktivering; Omnipod command labels in sentence case (Angi bolus, Les pulslogg, Hent pod-info).
urgent_alarm (core/ui) = Viktig varsel (user decision 2026-11-02, reverted from «Kritisk alarm»): the string covers every kind of alarm that can come from Nightscout, so the milder word fits better. Do not propose «Kritisk alarm» again. Splitting it into one string per alarm level is a possible future code change.

### Catch-up 2026-11-12 (new English 2026-11-05..08)
nb translations that another session had uploaded without approval (345 strings) were reviewed: about 90% kept.
After a docs change, look for unapproved strings by other users before translating from scratch.
Decided: calibration slope = stigningstall (matches the app status line, not «stigning»); mandatory (websockets) =
**påkrevd** (not «obligatorisk», wrong agreement with plural); donate = donere; websocket connection =
websocket-tilkobling; master phone = hovedenhetstelefonen; Force stop (Android) = Tvungen stopp; patient type
Pregnant = Gravid (Crowdin app string, local values-nb-rNO still says Graviditet); Omnipod "Show Suspend Delivery
button" = Vis knappen Pause levering på pumpeskjermen (the English wiki still quotes the old "Omnipod tab" label).

## Inconsistencies noticed 2026-11-08 (state on that day)
- mg/dL (62) vs mg/dl (16) in approved text: prefer mg/dL.
- "master" appears untranslated in 91 approved strings next to "hovedenhet" (214); prefer hovedenhet.
- Solved: Absorpsjonsinnstillinger and Logg sensorbytte are the app strings on Crowdin since 2026-11-01.

## Added 2026-11-28 (Omnipod 5, AP550, small pages)
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.
- base plate = baseplate (baseplaten) - app Equil strings and approved wiki; not "bunnplate"
- infusion set = infusjonssett
- patch pump = patch-pumpe (status row label: Patch-pumpe)
- Prime / Fill (app) = Prime / fylling; to prime = prime (primes, priming)
- Disconnect pump = Koble fra pumpen
- Pod Error = Pod-feil; Pod Expired = Podden er utløpt; Pod Hard End = Pod stopper helt; Pod Status = Pod-status (app)
- Check your BG. = Kontroller blodsukkeret.
- loop icon = loop-ikonet
- expanded status panel (main screen) = det utvidede statuspanelet
- Recent searches = Nylige søk
- Pair = Koble sammen; Unpair = Opphev sammenkobling; Pump History = Pumpehistorikk (app)
- pair wizard = veiviseren for sammenkobling; pairing code = sammenkoblingskode
- connection card = tilkoblingskortet
- base basal rate = profilens basaldose
- basal step / bolus step = basaltrinn / bolustrinn
- prompt (on the pump screen) = melding
- personal certificate = personlig sertifikat
- two-factor authentication = tofaktorautentisering
- 3rd party NFC scanning device = NFC-skanner fra tredjepart
- dimmed = nedtonet
- test builds only = bare testbygg
- Action bar = Handlingslinje
- Timezone traveling with pumps (anchor timezone-traveling-with-pumps) = Reise på tvers av tidssoner med pumper

### Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin
- Omnipod 5: Import certificate = Importer sertifikat; Omnipod 5 certificate imported = Omnipod 5-sertifikatet er importert;
  Unable to connect. = Kan ikke koble til.; Error importing certificate = Feil ved import av sertifikatet;
  Could not import the certificate. Please try again. = Kunne ikke importere sertifikatet. Vennligst prøv igjen.;
  Pump integration for Omnipod 5. = Pumpeintegrasjon for Omnipod 5.; Over 50.00 U left = Over 50,00 E igjen
- Omnipod 5 PDM fault names: Blockage detected = Blokkering oppdaget; Pod Out of Insulin = Podden er tom for insulin;
  Pod Shut-Off = Podden er slått av
- Omnipod 5: An earlier dose could not be confirmed with the pod, so a new one was not sent. = En tidligere dose kunne
  ikke bekreftes med poden, så en ny dose ble ikke sendt.; SMB uncertain message based on app smb_delivery_status_uncertain
- Omnipod 5 web page (Connect O5 to AAPS, Sign in with GitHub, Sign in) = kept English
- AP550: Insulin pump not bound = Insulinpumpen er ikke koblet sammen; Scan = Søk; QR code = QR-kode;
  QR code scan = Skann QR-kode; Bluetooth is connecting... = Bluetooth kobler til ...;
  Pump pair successes = Pumpen er sammenkoblet; Connect Status = Tilkoblingsstatus
- AP550: Stop pump Injection / Resume pump Injection = Stopp insulintilførsel / Gjenoppta insulintilførsel;
  Turn pump sound on/off = Slå pumpelyd på/av; Visualize basal as percentage = Vis basal i prosent
- AP550: Hypoglycemia risk alert = Varsel om risiko for hypo; 4-hour total bolus limit = Grense for total bolus på 4 timer;
  Daily total bolus limit = Daglig grense for total bolus; AAPS blood glucose data lost = AAPS har mistet blodsukkerdata
- AP550: Please confirm that the pump is within searchable range. = Kontroller at pumpen er innenfor rekkevidde.;
  Please confirm that the pump and phone bluetooth are enabled. = Kontroller at Bluetooth er slått på i både pumpen og
  telefonen.; Communication error, please reconnect the pump = Kommunikasjonsfeil, koble til pumpen på nytt

### To check
- The nb Omnipod5 agent found that the approved DASH page differs from the app: Pod Hard End "Pod avslutter" (app "Pod
  stopper helt"), Pod Status "Podstatus" (app "Pod-status"), Pod Expired "Pod-en er utløpt" (app "Podden er utløpt").
  The app wins; the DASH page is not fixed yet.
- prime: the AP550 page uses "fylling (priming)", Equil and the app use "Prime / fylling" and "prime/priming". Prefer
  the app form; check whether the AP550 page should match.
- base plate: "bunnplate" was used once (@244249, DailyLifeWithAaps/PumpsAndCannulas.md) and was corrected to "baseplaten" on 2026-11-28.
- Page title "How can I donate?" = "Hvordan kan jeg gi penger?" in the list above, but donate = donere was decided
  on 2026-11-12: check the title on Crowdin.
- pair/paired: batch 6 said pare/paret in prose, later fixes unified to sammenkobling/sammenkoblet. The later form
  wins; wiki prose can still have "paret".
- "Vennligst prøv igjen." (Omnipod 5 driver text above): Norwegian software mostly says "Prøv igjen." Decide when
  the driver strings reach Crowdin.
