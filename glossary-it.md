# Italian wiki and app glossary (AndroidAPSdocs + AndroidAPS, language it)

Style (user decision 2026-10-31): simple, clear, modern standard Italian, short sentences, common words.
Address the reader informally with "tu" (premi, seleziona, il tuo telefono), as modern Italian apps do. Buttons: infinitive or noun as Italian Android apps do.
Text quoted from the app keeps the app's own wording.
Product names, plugin names and abbreviations stay in Latin letters as in English (AAPS, Nightscout,
xDrip, Tidepool, GitHub, Android Studio, AAPS Builder, Autosens, SMB, CGM) unless the app uses a
local abbreviation (check app_all.json, e.g. for IOB / COB / ISF / IC / TDD / DIA): app words win.
Numbers: decimal comma (5,5 mmol/l), units as the app shows them.
Keep "AAPS" (never "AndroidAPS" unless the source says so).
UI labels: use the app's Italian string in bold, exactly as on screen. Current Italian app strings from
Crowdin are in <WORK>/app_all.json ({key,en,tr}); missing ones are being translated now
(<WORK>/app_missing_part*.out.json). If a label looks clearly wrong, use correct Italian and report it
as APP bug.
Labels of English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays) stay English
in bold; a short Italian explanation in brackets is fine.
SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (app words win; add decided terms here)
Take loop, bolus, basal, temp basal, extended bolus, temp target, profile, profile switch, carbs,
BG, sensor, pairing, master, client, scene, running mode, QuickWizard from the existing app
(app_all.json). Where the app uses two words for one English term, use the one in more approved
strings and report the other as APP bug.

## Links to other wiki pages
Link text that names another page must use that page's Italian title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Added 2026-11-07 (ConfigBuilder rewrite, AAPSClient iOS)
sync (phone) icon = icona del telefono; fingerstick = capillare; calibration pair = coppia; slope / offset = pendenza / scostamento
Open my workflow file = Apri il mio file workflow (setup page buttons in Italian, as existing U strings)
How can I donate? = Come posso fare una donazione? ("Come posso partecipare?" is "How do I participate?")
Sensitivity change (graph) = Variazione di sensibilità (app); websocket
zero-temping: "basale temporanea zero" vs plain "zero-temping" on other pages - proofreader to choose
GitHub and macOS labels stay English (Italian in brackets)

## Added 2026-11-08 (Dexcom Notification Reader, alarm settings)
Notification Reader = Lettore Notifiche (app); AAPS alarms channel = **Allarmi AAPS** (app)
trusted data source = origine dati affidabile (CompatiblesCgms keeps "sorgenti di dati affidabili" from its heading)
alarm volume = volume della sveglia; Sound / Volume / Vibration = Suono / Volume / Vibrazione
Android path Apps > Notifications = App > Notifiche
Android labels: DexcomG6/G7 keep them English, but SMSCommands @224891 uses "Consenti impostazioni con restrizioni" - not consistent yet

## Added 2026-11-28 (Omnipod 5, AP550)
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.
pump (in app labels) = micro (app: Storico micro, Disaccoppia micro); Pump History = Storico micro (app)
personal certificate = certificato personale; Omnipod 5 controller = controller Omnipod 5
grace period = periodo di tolleranza; two-factor authentication = autenticazione a due fattori
Discarding a pod = Scartare un pod; Fields (DASH section) = Campi; Pod Error = Errore pod (app, DASH)
Config Builder = Configurazione (app nav_configuration); hamburger menu = menu (☰)
Pair (button) = Associa (app); Unpair = Disaccoppia (app); pair wizard = procedura guidata di associazione
prompt (pump screen) = messaggio; overview screen (pump) = schermata panoramica; connection card = scheda della connessione
infusion set = set di infusione; tubing = catetere; prime only = solo caricamento

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- Omnipod 5: Import certificate = Importa certificato; Omnipod 5 certificate imported = Certificato Omnipod 5 importato; Error importing certificate = Errore durante l'importazione del certificato
- Omnipod 5 faults: Blockage detected = Occlusione rilevata (as DASH Occlusion Detected); Pod Out of Insulin = Insulina del pod esaurita; Pod Expired = Pod scaduto; Pod Shut-Off = Pod spento
- AP550: Insulin pump not bound = Micro non associato; Scan = Scansione; QR code scan = Scansione codice QR; Pump pair successes = Associazione micro riuscita
- AP550: Stop / Resume pump Injection = Ferma infusione micro / Riprendi infusione micro; Connect Status = Stato connessione; Turn pump sound on/off = Attiva/disattiva suono micro
- AP550: Visualize basal as percentage = Mostra basale in percentuale; Hypoglycemia risk alert = Avviso rischio ipoglicemia; 4-hour / Daily total bolus limit = Limite totale dei boli in 4 ore / Limite totale giornaliero dei boli

To check:
- conflict: Over 50.00 U left: page used "Oltre 50,00 U rimanenti" (marked "no app string yet"), but the app has overview_reservoir_concentration_value_over = "Oltre %1$s rimaste"; keep the app: "Oltre 50,00 U rimaste"
- conflict: Pod Expired: page used "Pod scaduto", DASH app has "Pod Scaduto"; keep the app spelling when quoting the DASH label

## Added 2026-11-29
- device discard = Scarta (Scarta patch, Scarta pod); already one word in the app.
- CareLevo titles and buttons use normal Italian case, not Title Case: "Rimuovi il nastro di sostegno", "Insulina bassa", "Avvia insulina", "BLE non connesso". Only the first word and names start with a capital letter.

## Added 2026-12-25

- Compatible phones (wiki page title) = Telefoni compatibili
- Food is shared through Nightscout (wiki heading) = I cibi sono condivisi tramite Nightscout
- %1$s copy %2$d = Copia %2$d %1$s
