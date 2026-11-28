# Norwegian Bokmål wiki glossary - DRAFT (AndroidAPSdocs + AndroidAPS, language nb)

Built 2026-11-08 from the approved nb wiki text (<WORK>/all.json, about 16 600 strings, 85% approved
by other translators) and the nb app strings (values-nb-rNO, <WORK>/app_terms.json). Their style is the
standard. Not yet reviewed by a native speaker.

## Style seen in the approved text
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
- zero-temp = null-basal (zero-temping)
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
- absorption = absorpsjon; Absorption settings = Absorpsjonsinnstillinger (approved wiki; app has "Absorberingsinnstillinger")
- Absorption cutoff = Absorpsjonsgrense
- hypo = hypo
- Pregnant (patient type) = Graviditet (app string "pregnant")

### Screens and navigation (v4)
- Config Builder / Configuration = Konfigurasjon (Config Builder stays English when the old name is meant)
- menu (☰) = menyen (☰)
- main screen / home screen = hovedskjermen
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
- pairing = sammenkobling (Pairing = Sammenkobler in app)
- firmware = fastvare
- master (phone) = hovedenheten; client = klient
- remote control = fjernstyring; remote monitoring = fjernovervåking
- reporting server = rapporteringsserver; uploader = opplaster
- trusted BG data source = pålitelig BS-datakilde
- backfill = utfylling av hull (backfill)
- offline (master) = frakoblet
- websockets = websockets ("Bruk websockets")
- companion app = hjelpeapp
- broadcast = kringkasting

### Build and technical
- browser build = nettleserbygg; build (noun) = bygget; repository = repositoryet
- workflow = arbeidsflyt
- App info (Android) = Appinfo; Force stop = Tving avslutning; Allow restricted settings = Tillat begrensede innstillinger
- Allow notification access = Tillat tilgang til varsler
- read-only = skrivebeskyttet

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

## Inconsistencies noticed (not fixed)
- mg/dL (62) vs mg/dl (16) in approved text: prefer mg/dL.
- "master" appears untranslated in 91 approved strings next to "hovedenhet" (214); prefer hovedenhet.
- App has both "Absorberingsinnstillinger" (app) and "Absorpsjonsinnstillinger" (approved wiki).
- App "Log sensor change" has two forms: "Logg sensorskifte" and "Logg sensorbytte"; the wiki uses sensorbytte.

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
