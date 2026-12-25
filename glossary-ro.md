# Romanian wiki and app glossary (AndroidAPSdocs + AndroidAPS, language ro)

Style (user decision 2026-10-31): simple, clear, modern standard Romanian, short sentences, common words.
Address the reader formally with "dumneavoastră" verb forms (apăsați, selectați, telefonul dumneavoastră). Buttons: infinitive or noun. Use correct diacritics ș ț (comma below), ă â î.
Text quoted from the app keeps the app's own wording.
Product names, plugin names and abbreviations stay in Latin letters as in English (AAPS, Nightscout,
xDrip, Tidepool, GitHub, Android Studio, AAPS Builder, Autosens, SMB, CGM) unless the app uses a
local abbreviation (check app_all.json, e.g. for IOB / COB / ISF / IC / TDD / DIA): app words win.
Numbers: decimal comma (5,5 mmol/l), units as the app shows them.
Keep "AAPS" (never "AndroidAPS" unless the source says so).
UI labels: use the app's Romanian string in bold, exactly as on screen. Current Romanian app strings from
Crowdin are in <WORK>/app_all.json ({key,en,tr}); missing ones are being translated now
(<WORK>/app_missing_part*.out.json). If a label looks clearly wrong, use correct Romanian and report it
as APP bug.
Labels of English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays) stay English
in bold; a short Romanian explanation in brackets is fine.
SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (app words win; add decided terms here)
Take loop, bolus, basal, temp basal, extended bolus, temp target, profile, profile switch, carbs,
BG, sensor, pairing, master, client, scene, running mode, QuickWizard from the existing app
(app_all.json). Where the app uses two words for one English term, use the one in more approved
strings and report the other as APP bug.

## Links to other wiki pages
Link text that names another page must use that page's Romanian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Added 2026-11-07 (ConfigBuilder rewrite, AAPSClient iOS)
SettingUpAaps/YourAapsProfile.md = Profilul dumneavoastră AAPS
Open my workflow file = Deschideți fișierul meu workflow; Tab switcher = Comutatorul de file
How can I donate? = Cum pot face o donație? ("Cum pot participa?" is "How do I participate?")
mobile (phone) icon = pictogramă telefon; Peak = Vârf (app); Configuration = Configurație (app)
graph labels (app): Insulină activă, Carbohidrați la bord, Modificarea sensibilității; BAS = BAZ
plugin = Module in the app; some unapproved wiki strings say "Pluginurile" - proofreader to decide

## Added 2026-11-08 (Dexcom Notification Reader, alarm settings)
Notification Reader = Cititor notificări; Permissions required = Permisiuni necesare; Notification Access = Acces la notificări; Allow = Acordați (app)
Mute for 5 minutes / Silence alarm / Silence and close = Amuțiți pentru 5 minute / Opriți sunetul / Opriți sunetul și închideți (app)
Override Do Not Disturb = Suprascrieți modul Nu Deranjați; AAPS alarms = Alarme AAPS (app)
Android: Allow notification access = Permiteți accesul la notificări; Allow restricted settings = Permiteți setările restricționate
backfill = completarea datelor lipsă (backfill); follower modes = moduri de urmăritor; uploader = aplicația care încarcă datele (uploader)
trusted BG data source = sursă de date de glicemie de încredere

## Added 2026-11-28 (Omnipod 5, AP550)
pod = pompă (app, OmnipodDASH page); Omnipod 5 controller / PDM = telecomanda Omnipod 5 / telecomandă (app)
personal certificate = certificat personal; engineering mode = mod inginer (app); grace period = perioadă de grație; two-factor authentication = autentificarea în doi pași
log files = fișierele jurnal; Where can I get help = Unde pot primi ajutor; Bluetooth Troubleshooting (link text) = Depanarea Bluetooth
Config Builder (renamed in v4) = Configurație (app); pair wizard = asistentul de asociere; overview screen (pump plugin) = ecranul de prezentare
infusion set = set de perfuzie; prompts (pump screens) = mesaje; Pump History = Istoric pompă (app); Unpair = Dezasociați (app)
link text "Timezone traveling with pumps" = Schimbarea fusului orar cu pompele
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- Omnipod 5: Import certificate = Importați certificatul; Error importing certificate = Eroare la importul certificatului; Unable to connect. = Nu se poate conecta.
- Omnipod 5 alarms: Blockage detected = Blocaj detectat; Pod Out of Insulin = Pompa nu mai are insulină; Pod Shut-Off = Pompă oprită; Check your BG. = Verificați glicemia.
- Omnipod 5: Over 50.00 U left = Peste 50,00 U rămase; SMB "unable to verify" message follows the app string smb_delivery_status_uncertain
- AP550: Insulin pump not bound = Pompa de insulină nu este asociată; Scan = Scanare; QR code scan = Scanare cod QR; Connect Status = Stare conexiune
- AP550: Stop / Resume pump Injection = Opriți administrarea / Reluați administrarea; Turn pump sound on/off = Porniți/opriți sunetul pompei; Visualize basal as percentage = Afișați bazala ca procent
- AP550: Hypoglycemia risk alert = Alertă de risc de hipoglicemie; 4-hour / Daily total bolus limit = Limita totală de bolus pe 4 ore / Limita totală zilnică de bolus; AAPS blood glucose data lost = Date de glicemie AAPS pierdute

To check:
- (no conflicts with the glossary found)

## Added 2026-11-29
- device discard = Eliminați (one word for all buttons that throw away a used patch or pod): Eliminați pompa (Omnipod), Eliminați plasturele (patch). Not "Renunțați" (= give up); "Renunțați" stays for discarding unsaved changes.

## Added 2026-12-25

- Compatible phones (wiki page title) = Telefoane compatibile
- Food is shared through Nightscout (wiki heading) = Alimentele sunt partajate prin Nightscout
- Overview watchface = Cadran cu prezentare generală
- Glucose circle (watch) = Cercul glicemiei
- Insulin now (watch) = Insulina acum
- %1$s copy %2$d = %1$s copie %2$d
