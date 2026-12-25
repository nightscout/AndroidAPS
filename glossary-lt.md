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
- App info / Force stop (Android) = Programos informacija / Priverstinai sustabdyti (Lithuanian first; English in brackets only where a string already had it; see "Android menu names")
- Explanation (Diataxis doc type) = Paaiškinimas

## Android menu names (2026-11-29)
Android and Google system menus, buttons and paths are translated with the usual Android wording of this language, the same word everywhere. Not checked on a real phone yet.
- Settings (Android menu) = Nustatymai (not checked on a phone)
- Apps (Android menu) = Programos (not checked on a phone)
- App info (Android menu) = Programos informacija (not checked on a phone)
- Force stop (Android button) = Priverstinai sustabdyti (not checked on a phone)
- Storage (Android menu) = Saugykla (not checked on a phone)
- Clear cache (Android button) = Išvalyti talpyklą (not checked on a phone)
- Uninstall (Android button) = Pašalinti (not checked on a phone)
- OK (Android dialog button) = Gerai (not checked on a phone)
- Notifications (Android menu) = Pranešimai (not checked on a phone)
- All <app> notifications (Android toggle) = Visi <app> pranešimai (not checked on a phone)
- Permissions (Android menu) = Leidimai (not checked on a phone)
- Location (Android permission) = Vietovė (not checked on a phone)
- Allow all the time (Android permission option) = Leisti visada (not checked on a phone)
- Nearby devices (Android permission) = Netoliese esantys įrenginiai (not checked on a phone)
- See all apps (Android menu) = Žr. visas programas (not checked on a phone)
- Show system (Android menu) = Rodyti sistemą (not checked on a phone)
- Battery (Android menu) = Akumuliatorius (not checked on a phone)
- App battery usage (Android menu) = Programos akumuliatoriaus naudojimas (not checked on a phone)
- Unrestricted (Android battery option) = Neribojama (not checked on a phone)
- Not optimized (older Android battery option) = Neoptimizuota (not checked on a phone)
- Allow background usage (Android battery option) = Leisti naudoti fone (not checked on a phone)
- Special access > Battery optimization (Huawei menu) = Speciali prieiga > Akumuliatoriaus optimizavimas (not checked on a phone)
- Allow notification access (Android toggle) = Leisti pasiekti pranešimus (not checked on a phone)
- Controlled by Restricted Setting (Android note) = Valdoma apriboto nustatymo (not checked on a phone)
- Allow restricted settings (Android menu) = Leisti apribotus nustatymus (not checked on a phone)
- Allow from this source (Android toggle) = Leisti iš šio šaltinio (not checked on a phone)
- Connected devices (Android menu) = Prijungti įrenginiai (not checked on a phone)
- Forget (Android Bluetooth button) = Pamiršti (not checked on a phone)
- About phone (Android menu) = Apie telefoną (not checked on a phone)
- Software information (Samsung menu) = Programinės įrangos informacija (not checked on a phone)
- Build number (Android menu) = Versijos numeris (not checked on a phone)
- Developer options (Android menu) = Kūrėjo parinktys (not checked on a phone)
- Auto system update (Android developer option) = Automatiniai sistemos naujiniai (not checked on a phone)
- USB debugging (Android developer option) = USB derinimas (not checked on a phone)
- Wireless debugging (Android developer option) = Belaidis derinimas (as in @203954; AOSP may say "Belaidžio ryšio derinimas"; not checked on a phone)
- Pair new device (Android wireless debugging) = Susieti naują įrenginį (already in @203954; not checked on a phone)
- Apps from unverified developers (Android developer option) = Programos iš nepatvirtintų kūrėjų (not checked on a phone)

## Added 2026-12-25

- Resistant +x% (chip) = Atsparus +%1$d%%
- Sensitive −x% (chip) = Jautrus −%1$d%%
- Ends (scene) = Baigsis
- Ongoing (one-off scene, always has an end) = Vienkartinis
- slow absorption = lėtas įsisavinimas
- Liquor = Stiprusis alkoholis
- Load target from = Įkelti tikslą iš
- Status lights settings = Būklės indikatorių nustatymai
- Compatible phones (wiki page title) = Suderinami telefonai
- Food is shared through Nightscout (wiki heading) = Maistas bendrinamas per Nightscout
- Overview watchface = Pagrindinio ekrano ciferblatas
- Glucose circle (watch) = Glikemijos apskritimas
- Insulin now (watch) = Insulinas dabar
- %1$s copy %2$d = %1$s kopija %2$d
