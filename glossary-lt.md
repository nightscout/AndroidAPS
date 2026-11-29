# Lithuanian wiki and app glossary (AndroidAPSdocs + AndroidAPS, language lt)

Style (user decision 2026-10-31): simple, clear, modern standard Lithuanian, short sentences, common words.
Address the reader formally with "jūs" (spauskite, pasirinkite, jūsų telefonas). Buttons: infinitive or noun as Lithuanian Android apps do.
Text quoted from the app keeps the app's own wording.
Product names, plugin names and abbreviations stay in Latin letters as in English (AAPS, Nightscout,
xDrip, Tidepool, GitHub, Android Studio, AAPS Builder, Autosens, SMB, CGM) unless the app uses a
local abbreviation (check app_all.json, e.g. for IOB / COB / ISF / IC / TDD / DIA): app words win.
Numbers: decimal comma (5,5 mmol/l), units as the app shows them.
Keep "AAPS" (never "AndroidAPS" unless the source says so).
UI labels: use the app's Lithuanian string in bold, exactly as on screen. Current Lithuanian app strings from
Crowdin are in <WORK>/app_all.json ({key,en,tr}); missing ones are being translated now
(<WORK>/app_missing_part*.out.json). If a label looks clearly wrong, use correct Lithuanian and report it
as APP bug.
Labels of English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays) stay English
in bold; a short Lithuanian explanation in brackets is fine.
SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (app words win; add decided terms here)
Take loop, bolus, basal, temp basal, extended bolus, temp target, profile, profile switch, carbs,
BG, sensor, pairing, master, client, scene, running mode, QuickWizard from the existing app
(app_all.json). Where the app uses two words for one English term, use the one in more approved
strings and report the other as APP bug.

## Links to other wiki pages
Link text that names another page must use that page's Lithuanian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Decisions (2026-10-31)
- sensor = jutiklis (app: 39 strings vs 11 "sensorius"); fix wiki "sensorius" in the consistency pass
- app abbreviations: AIO (IOB), AAO (COB), JIF (ISF), IA (IC), KG (BG), LT (TT), NDM (UAM), IVT (DIA), NGJ (CGM)
- smoothing = glodinimas; branch = atšaka; fork / commit stay English

## Added 2026-11-07 (ConfigBuilder rewrite, AAPSClient iOS)
WearOS/WearOsSmartwatch.md = Wear OS išmanusis laikrodis; YourAapsProfile = Jūsų AAPS profilis
Getting-Started/CompatiblePumps = Suderinamos pompos; KeyAapsFeatures = Pagrindinės AAPS funkcijos
Config Builder (old name) = Konfigūratorius; Manage sheet = meniu Valdymas; search bar = paieškos juosta
zero-temping = nulinė laikina bazė; Pregnant = Nėščioji (app); APS category = DKS (app); Basal (graph) = Valandinė bazė (app)
websockets: spelled "websockets" and "WebSocket" on approved strings - choose one later
macOS, GitHub and AAPS Builder labels stay English

## Added 2026-11-08 (Dexcom Notification Reader, alarm settings)
Notification Reader = Pranešimų skaitytuvas (app); AAPS alarms (Android notification group) = AAPS įspėjimai (app)
alarm in body text = signalas; trusted BG data source = patikimas glikemijos duomenų šaltinis
backfill = trūkstamų duomenų užpildymas (backfill); trend arrow = tendencijos rodyklė; alarm volume (Android) = žadintuvo garsumas
Android labels stay English with Lithuanian in brackets (Allow notification access, App info, Allow restricted settings)
Open: app alarm_silence = "Nutildyti" (same as Mute); better "Nutildyti signalą"

## Added 2026-11-28 (Omnipod 5, AP550)
driver (pump) = tvarkyklė; personal certificate = asmeninis sertifikatas; Omnipod 5 controller = Omnipod 5 valdiklis
engineering mode = inžinerinis režimas (app); grace period (pod) = papildomas laikas; two-factor authentication = dviejų veiksnių autentifikavimas
infusion set = infuzijos sistema (app); pump prompt (pump screen message) = raginimas; pair wizard = susiejimo vediklis
Pod Error = Pod klaida (app); Pod Expired = Pod naudojimo pabaiga (app); Over %1$s left = Liko daugiau nei %1$s (app)
link text "Timezone traveling with pumps" (section of the TimezoneTraveling page) = Kelionės per laiko juostas su pompomis
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.
- Android system labels: the line in "Added 2026-11-08" ("Android labels stay English with Lithuanian in brackets") is replaced by the rule of 2026-11-21: Android system labels use the localized Android wording.

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- Omnipod 5: Import certificate = Importuoti sertifikatą; Error importing certificate = Klaida importuojant sertifikatą; Unable to connect. = Nepavyko prisijungti.
- Omnipod 5 alarms: Blockage detected = Aptiktas užsikimšimas (as DASH "Occlusion Detected"); Pod Out of Insulin = Pod baigėsi insulinas; Pod Shut-Off = Pod išsijungė; Check your BG. = Pasitikrinkite glikemiją.
- Omnipod 5: SMB "unable to verify" message follows the DASH app string smb_delivery_status_uncertain
- AP550: Insulin pump not bound = Insulino pompa nesusieta; Scan = Skenuoti; QR code scan = Nuskaityti QR kodą (as app client_setup_scan_button); Connect Status = Ryšio būsena
- AP550: Stop / Resume pump Injection = Sustabdyti / Atnaujinti pompos tiekimą; Turn pump sound on/off = Įjungti / išjungti pompos garsą; Visualize basal as percentage = Rodyti bazę procentais
- AP550: Hypoglycemia risk alert = Hipoglikemijos rizikos įspėjimas; 4-hour / Daily total bolus limit = 4 valandų / Paros bendro boluso riba; AAPS blood glucose data lost = AAPS glikemijos duomenys prarasti

To check:
- (no conflicts with the glossary found)

## Added 2026-11-29 (review of unapproved wiki strings)
- patch pump = patch pompa (app patch_pump; not "pompa be vamzdelio (patch)" or "pleistrinė pompa")
- set change = infuzijos sistemos keitimas (not "infuzijos rinkinys")
- on / off (xDrip toggle value) = įjungta / išjungta
- native (Combo) driver = integruota tvarkyklė
- Maintenance (app tab) = Servisas (app)
- firewall = ugniasienė
- App info / Force stop (Android) = Programos informacija / Priverstinai sustabdyti (in brackets after the English label)
- Explanation (Diataxis doc type) = Paaiškinimas
