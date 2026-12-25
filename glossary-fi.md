# Finnish app and wiki glossary (AndroidAPS + AndroidAPSdocs, language fi)

Built 2026-11-28. The Finnish APP was only about 1% translated (57 strings, mostly Wear OS), but the
Finnish WIKI was about 89% translated (15788 strings, none approved). So the words here come mainly
from the wiki. The wiki kept most app labels in English (because the app had no Finnish text) and
often gave the Finnish meaning in brackets, for example "Temp Basal (tilapäinen basaali)". Those
Finnish words in brackets and in running text are the base of this glossary.

**The app UI words will be created from this glossary next**, so that the wiki and the app match.
After that, a consistency pass in the wiki must replace the English labels in bold (`**Manage**`,
`**Configuration**`, `**Treatments**` ...) with the new Finnish app labels.

Choices with no clear wiki word are marked "(chosen 2026-11-28, best effort)". Not yet reviewed by a
native speaker; the marked words need that review first.

## Style (from the wiki text)
- Simple, clear standard Finnish (yleiskieli). Short sentences, common words.
- Address the reader with "sinä", as the wiki does (voit 590 strings, sinun 249; "te/voitte" 0). Do not
  write the pronoun "sinä" where the verb form is enough: "Voit valita", "Napauta", "Valitse".
- Instructions: imperative singular: "Napauta", "Valitse", "Avaa", "Syötä", "Ota käyttöön", "Poista käytöstä".
- Headings in the wiki: noun form with -minen, as the wiki does: "Pumpun irrottaminen", "Boluksen
  peruminen", "Profiilin vaihto".
- App buttons and actions: imperative singular, as Finnish Android apps do: "Tallenna", "Peruuta",
  "Sulje", "Lisää", "Muokkaa", "Poista", "Vahvista", "Yritä uudelleen", "Jatka", "Ota käyttöön". Screen
  names, menu items and tabs: nouns ("Asetukset", "Hoidot", "Tilastot"). Status: participle or "on
  käytössä" ("Keskeytetty", "Käytössä", "Ei käytössä").
- Capital letter only at the start of a label: "Tilapäinen tavoite", "Näytä puhelimen akku" (not
  "Näytä Puhelimen Akku").
- Compounds: one word where Finnish makes one ("basaalitaso", "verensokerilähde", "kanyylin vaihto"
  stays two words as the wiki writes it). A name or abbreviation + word gets a hyphen: "AAPS-asetukset",
  "CGM-sovellus", "SMB-algoritmi". A multi-word name + word: space + hyphen: "Wear OS -kello",
  "Omnipod DASH -pumppu", "Open Loop -tila".
- Case endings on abbreviations and names with a colon where Finnish needs it: AAPS:n, AAPS:ää,
  SMB:tä, IOB:n, TT:tä, APK:n. Names that read as words take the ending directly: Nightscoutiin,
  xDripissä, Tidepooliin, Androidin.
- Numbers: decimal comma (4,4 mmol/L; 0,05 U/h). Ranges with an en dash and no spaces: 30–40 min,
  70–180 mg/dL. Percent with a space: 100 %, 30–250 %. Thousands with a space: 10 080.
- Units as the wiki writes them: mmol/L and mg/dL (77 and 90 strings, no other form), U (insulin
  units, app units_short), U/h (rate), g (carbs), h and min (hours, minutes), "klo 14.30" for clock
  times in prose. In prose "yksikkö/yksikköä" is fine: "2 yksikköä insuliinia".
- Quotes: Finnish ”...” (same mark on both sides). The wiki uses this (716 strings). App strings may
  keep straight "...".
- "esim." for "e.g." (117 strings); "eli" for "i.e.".
- Keep "AAPS" (never "AndroidAPS" unless the source says so).
- English kept (names and fixed abbreviations): AAPS, AAPSClient, Nightscout, NSClient, Tidepool,
  xDrip(+), Juggluco, BYODA, Autosens, Autotune, Dynamic ISF / DynISF, SMB, AMA, UAM, IOB, COB, ISF,
  IC, DIA, TDD, TBR, BGI, LGS, TIR, CGM, PIN, SMS, APK, Wear OS, Careportal, keystore, fork, commit,
  workflow (GitHub), secret (GitHub), widget, OpenAPS SMB, Superbolus.
- UI labels in the wiki: the app's Finnish string in bold, exactly as on screen. Until a label exists
  in Finnish on Crowdin, the wiki keeps the English label and may add the Finnish meaning in brackets.
- English-only tools (GitHub, Android Studio, AAPS Builder page, pump displays, xDrip+ menus): English
  label in bold, short Finnish explanation in brackets is fine.
- SMS commands, JSON keys, anchors, code, file and image names: unchanged.

## Terms (EN = fi). App label wins for UI words once it exists.

### Loop and modes
- loop = loop (loopin, loopissa); Loop (plugin/menu) = Loop
- closed loop = closed loop (wiki keeps it: 124 strings); in prose "suljettu loop" is allowed once to explain
- open loop = open loop (Open Loop -tila); full closed loop = Full Closed Loop (FCL); hybrid closed loop = hybridi closed loop (HCL)
- Low Glucose Suspend (LGS) = Low Glucose Suspend (LGS) as a mode name; meaning: matalan verensokerin keskeytys
- running mode = käyttötila (12 strings; toimintatila 1); mode = tila
- suspend loop = Keskeytä loop; loop suspended = Loop keskeytetty; resume = Jatka
- disable loop = Poista loop käytöstä
- disconnect pump = Irrota pumppu; reconnect pump = Yhdistä pumppu uudelleen; disconnected = Irrotettu
- suspend (pump delivery) = keskeyttää (Keskeytä annostelu); suspended (pump) = Keskeytetty

### Glucose and targets
- BG / blood glucose = verensokeri (prose); short label = VS (app pref_show_bg "Näytä VS")
- glucose = glukoosi; BG source = verensokerilähde; BG value = verensokeriarvo; BG check = verensokerin mittaus
- fingerstick = sormenpäämittaus; CGM reading = CGM-lukema
- target = tavoite; target range = tavoitealue; low / high target = alempi / ylempi tavoite
- temp target / TT = tilapäinen tavoite (TT) (118 strings); Temp Target Presets = tilapäisten tavoitteiden esiasetukset
- Eating soon (TT) = Ateria pian (chosen 2026-11-28, best effort; wiki kept "Eating soon" 24)
- Activity (TT) = Aktiivisuus; Hypo (TT) = Hypo
- hypo / hypoglycemia = hypo / hypoglykemia; hyper / hyperglycemia = hyperglykemia
- time in range (TIR) = aika tavoitealueella (TIR)
- delta = delta; avg delta = keskimääräinen delta
- prediction = ennuste; prediction lines = ennusteviivat; deviation = poikkeama
- smoothing = tasoitus (Average smoothing = keskiarvotasoitus, Exponential = eksponentiaalinen tasoitus, No Smoothing = ei tasoitusta)

### Insulin and dosing
- insulin = insuliini; bolus = bolus (boluksen, boluksia); basal = basaali
- basal rate = basaalitaso (180 strings); basal profile = basaaliprofiili
- temp basal / TBR = tilapäinen basaali (TBR); cancel temp basal = Peru tilapäinen basaali
- zero temp = nollabasaali (chosen 2026-11-28, best effort; wiki "nolla" in context)
- extended bolus = jatkettu bolus (54 strings)
- meal bolus = ateriabolus; correction bolus = korjausbolus; pre-bolus = ennakkobolus (chosen 2026-11-28, best effort)
- SMB / Super Micro Bolus = SMB; UAM / unannounced meals = UAM / ilmoittamattomat ateriat
- IOB / insulin on board = IOB / aktiivinen insuliini; COB / carbs on board = COB / aktiiviset hiilihydraatit
- ISF = ISF (insuliiniherkkyys); IC / I:C = IC (hiilihydraattisuhde)
- DIA = DIA (insuliinin vaikutusaika); peak / peak time = huippu / huippuaika
- TDD / total daily dose = TDD / päivän kokonaisinsuliiniannos
- max IOB = max IOB (label kept as in source) / suurin sallittu IOB in prose; max basal = maksimibasaalitaso; max bolus = maksimibolus
- Superbolus = Superbolus; insulin units = U (yksikköä in prose); Units = Yksiköt
- delivery = annostelu; insulin delivery = insuliinin annostelu
- insulin concentration = insuliinin pitoisuus; insulin nickname = lempinimi

### Carbs and food
- carbs = hiilihydraatit (300 strings); short label where space is tight = HH (chosen 2026-11-28, best effort)
- eCarbs / extended carbs = jatketut hiilihydraatit (eCarbs)
- carb absorption = hiilihydraattien imeytyminen; absorption = imeytyminen
- meal = ateria; Food (Manage) = Ruoka; food database = ruokatietokanta

### Profile and sensitivity
- profile = profiili; local profile = paikallinen profiili; profile name = profiilin nimi
- profile switch = profiilin vaihto (55 strings); do profile switch (button) = Vaihda profiili
- profile percentage = profiilin prosenttiosuus; percentage = prosenttiosuus
- time shift = ajansiirto (18; aikasiirto 8)
- sensitivity = herkkyys; sensitivity detection = herkkyyden tunnistus
- Sensitivity AAPS / Oref1 / WeightedAverage = plugin names, kept as in source
- Autosens / Autotune = Autosens / Autotune; autosens ratio = Autosens-suhde; Dynamic ISF = Dynamic ISF (DynISF)
- Profile helper = Profiiliapuri (chosen 2026-11-28, best effort; wiki kept "Profile Helper")

### Devices
- pump = pumppu (pumpun); insulin pump = insuliinipumppu; pump driver = pumppuajuri; driver = ajuri
- pod = podi (podin; 456 strings); patch = patch; patch pump = patch-pumppu
- reservoir / cartridge = säiliö / insuliinisäiliö (ampulli only where the pump maker says so)
- cannula = kanyyli; infusion set = infuusiosetti
- prime = esitäyttö; fill = täyttö; Prime/Fill = Esitäyttö/täyttö
- pump site change = kanyylin vaihto; reservoir change = säiliön vaihto; insulin change = insuliinin vaihto
- pump battery = paristo; phone battery = akku; battery change = pariston vaihto; low battery = paristo vähissä
- sensor = sensori (262 strings); sensor change = sensorin vaihto; warm-up = lämpenemisvaihe; calibration = kalibrointi
- transmitter = lähetin; occlusion = tukos (occlusion alarm = tukoshälytys)
- pairing / pair = pariksi yhdistäminen / yhdistää pariksi (button: Yhdistä pariksi); unpair = Pura pariliitos
- Bluetooth bonding = Bluetooth-sidonta; device = laite; phone = puhelin; smartphone = älypuhelin
- smartwatch / watch = älykello / kello; watchface = kellotaulu; tile = ruutu (app pref_tile_settings "Ruudut")
- complication (Wear OS) = komplikaatio (chosen 2026-11-28, best effort; app pref_complication_settings "Lisäosa" clashes with plugin)
- widget = widget; home screen = aloitusnäyttö

### Screens, menus, buttons
- Overview = Yleisnäkymä; main screen = päänäkymä (90; päänäyttö 17)
- screen (in AAPS) = näkymä; phone display = näyttö; Display (settings group) = Näyttö
- Manage (sheet) = Hallinta (chosen 2026-11-28, best effort; wiki kept "Manage" 196); sheet = paneeli
- Configuration / Config Builder = Kokoonpano (wiki H1 "Kokoonpano (Config Builder)")
- Preferences / Settings = Asetukset; Plugin settings = Lisäosan asetukset; Open plugin = Avaa lisäosa
- plugin = lisäosa (128; plugin 73)
- Treatments = Hoidot; treatment = hoito; Treatments history = Hoitohistoria (chosen 2026-11-28, best effort)
- Actions = Toiminnot (app label_actions_tile); action = toiminto
- Careportal = Careportal (kept); careportal entry = Careportal-merkintä
- Calculator / bolus wizard = Laskuri / boluslaskuri (48 strings)
- QuickWizard = Pikalaskuri (chosen 2026-11-28, best effort; app Wear tile has "Pikavelho", wiki kept "QuickWizard")
- QuickLaunch = Pikatoiminnot; QuickLaunch toolbar = pikatoimintopalkki (chosen 2026-11-28, best effort)
- Setup Wizard = ohjattu käyttöönotto (wiki)
- Objectives = Tehtävät (prose "tehtävä" 137 strings); objective N = tehtävä N
- History browser = Historiaselain; Statistics = Tilastot; Maintenance = Ylläpito
- Global search = Yleinen haku
- Export / Import settings = Vie asetukset / Tuo asetukset; log files = lokitiedostot
- master password = pääsalasana; password = salasana
- protection = suojaus; settings protection = asetusten suojaus; bolus protection = boluksen suojaus
- menu = valikko; tab = välilehti; button = painike; dialog = valintaikkuna (58; ikkuna 40); checkbox = valintaruutu
- Cancel = Peruuta; Save = Tallenna; Close = Sulje; OK = OK; Add = Lisää; Edit = Muokkaa; Delete = Poista
- Retry = Yritä uudelleen; Confirm = Vahvista; Refresh = Päivitä; Clone = Kloonaa; Yes / No = Kyllä / Ei
- Select = Valitse; Set = Aseta (app); Next / Back = Seuraava / Takaisin; Start / Stop = Aloita / Lopeta
- Enabled / Disabled = Käytössä / Ei käytössä; enable / disable (verb) = ota käyttöön / poista käytöstä; On / Off = Päällä / Pois

### Automation
- Automation = Automaatio; automation rule = automaatiosääntö
- trigger = laukaisin (23 strings); condition = ehto; precondition = esiehto (chosen 2026-11-28, best effort); action = toiminto
- scene = tilanne, pl. tilanteet (chosen 2026-11-28, best effort; wiki kept "scene" in 141 strings; app Wear tile "Näkymä" is wrong, näkymä = screen)
- scene template = tilannepohja (chosen 2026-11-28, best effort)
- Run automations = Suorita automaatiot

### Remote, sync and alerts
- master (phone) = master (masterin, masterissa) - kept as the wiki does (305 strings)
- client = client (clientin, clientissa) - kept as the wiki does (287); client control = client-ohjaus (changed 2026-11-28, see the app round section)
- AAPSClient = AAPSClient; NSClient = NSClient; follower = seuraaja; following = seuranta
- caregiver = omainen, pl. omaiset (chosen 2026-11-28, best effort; wiki kept "caregiver" 67)
- remote control = etäohjaus; remote monitoring = etäseuranta
- sync / synchronization = synkronointi
- upload (to Nightscout) = lähettää (lähetetään Nightscoutiin); download = ladata
- Nightscout token / access token = käyttötunniste (51 strings); admin token = admin-käyttötunniste
- reporting server = raportointipalvelin; cloud = pilvi; cloud directory = pilvikansio
- SMS Communicator = SMS-viestintä (chosen 2026-11-28, best effort; wiki kept the English plugin name)
- SMS commands = SMS-komennot; authenticator app = todennussovellus
- alarm = hälytys; alert = hälytys (pump/pod alert) or varoitus (warning message); warning = varoitus
- urgent alarm = kiireellinen hälytys; notification = ilmoitus; reminder = muistutus
- note (careportal entry) = muistiinpano; note (wiki box) = Huom.; announcement = tiedote; question = kysymys; exercise = liikunta

### Build and technical (wiki)
- build (verb / noun) = rakentaa / rakentaminen; browser build = selainrakennus
- repository = repositorio; branch = haara; dev branch = dev-haara; workflow = workflow (GitHub)
- keystore = keystore (keystoren); signing = allekirjoitus; signed APK = allekirjoitettu APK
- release / release notes = julkaisu / julkaisutiedot; update (verb) = päivittää; install = asentaa
- backup = varmuuskopio; to back up = varmuuskopioida
- troubleshooting = vianmääritys; log = loki; developer options = Kehittäjäasetukset (Android)

## Links to other wiki pages
Link text that names another page must use that page's Finnish title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. No H1 is approved yet; the translated H1s are in <WORK>/h1.json.

## Inconsistencies in the wiki (the word to use first; fix the other in the consistency pass)
- main screen: päänäkymä (90) over päänäyttö (17).
- dialog: valintaikkuna (58) over ikkuna (40) and dialogi (10).
- time shift: ajansiirto (18) over aikasiirto (8).
- running mode: käyttötila (12) over toimintatila (1); "Loop mode" was given as "loopin toimintatila".
- configuration: Kokoonpano (34) over määritys (33) for the screen; "määrittää / määritys" stays the
  verb for "set up / configure".
- workflow: wiki has workflow (61) and työnkulku (39/64 incl. inflections). Use "workflow" when the
  GitHub page is meant; do not mix both on one page.
- pairing: pariksi yhdistäminen (119) over plain yhdistäminen (used also for "connect").
- disabled: "ei käytössä" (state) and "poistettu käytöstä" (after an action); not "pois päältä".
- alert: wiki uses hälytys (35), varoitus (12), English Alert (69 kept labels). Pump/pod alert = hälytys.
- BG: verensokeri (334) in prose; "BG" (92) only in kept English labels; VS (10) as short label.
- prime: esitäyttö (8) for prime, täyttö (24) for fill; some strings use täyttö for both.
- cartridge: säiliö (5) and ampulli (6). Use säiliö, except where the pump's own name is ampulli.
- insulin units: U (86) over "yks" (12); IU only in quotes.
- release: julkaisu for a release, versio for a version; both are used for "release".
- objectives: "Objectives" (172 kept label) and "tehtävä" (137); also "Objectives-tehtävät" in the H1 of
  CompletingTheObjectives. Use "Tehtävät" after the app label exists.
- tile: "ruutu" (24) and "tile-ruutu" (Scene-tile-ruutu). Use "ruutu": "Tilanne-ruutu".

## Decisions (2026-11-28)
- Address: sinä forms (voit, sinun, imperative singular), as the whole wiki does. Never te/Te.
- Master and client stay as loanwords (masterin, clientin), because the wiki uses them in more than
  300 strings and the app name is AAPSClient. Open question for a native reviewer: pääpuhelin /
  asiakaslaite would be pure Finnish.
- Closed loop / open loop stay English as mode names, as the wiki does.
- The units mmol/L and mg/dL keep the English capital L as the wiki does (no mmol/l in 77 strings).
- New Finnish app labels for menus the wiki kept in English: Yleisnäkymä, Hallinta, Hoidot,
  Hoitohistoria, Toiminnot, Kokoonpano, Asetukset, Tehtävät, Automaatio, Ruoka, Historiaselain,
  Tilastot, Ylläpito, Pikalaskuri, Pikatoiminnot, Tilanne. After they are on Crowdin, replace the
  English bold labels in the wiki.

Clear app errors seen (fix on Crowdin):
- pref_display_settings "Display" = "Näytto" (typo; should be Näyttö)
- label_scene_tile "Scene" = "Näkymä" (means screen/view; should be the scene word, Tilanne)
- pref_complication_settings "Complication" = "Lisäosa" (lisäosa = plugin; should be Komplikaatio)
- label_quick_wizard_tile "Quick Wizard" = "Pikavelho" (should be the QuickWizard word, Pikalaskuri)
- settings_unreadable_what_to_do: "Retry closes AAPS and starts it again" became "Yritä sulkea
  AAPS-sovellus ja käynnistää se uudelleen" (= "Try to close AAPS"); the button name is lost. Should start
  "Yritä uudelleen sulkee AAPS:n ja käynnistää sen uudelleen."
- pref_show_phone_battery "Näytä Puhelimen Akku" (capitals; should be Näytä puhelimen akku)
- identification_not_set "dev tilassa" (should be dev-tilassa)
- pref_show_basal_rate "Näytä basaali" (should be Näytä basaalitaso)
- pref_show_temp_target "Näytä Tilapäinen Tavoite" (capitals)

## Added 2026-11-28 (app round)
The Finnish app was translated from about 1% to 100% in one day, in 18 parts. These are the
decisions of the consistency pass after that. They win over older lines above.

### Decisions
- client (AAPS client phone) = client, with Finnish endings: clientin, clientit, clientia, clientien,
  clienteissa, clienteilta; compounds client-laite, client-tila, client-ohjaus. Not "asiakaslaite".
  master = master (masterin, masterissa, master-AAPS). "main phone" in the English = pääpuhelin.
- client control = client-ohjaus (Salli client-ohjaus).
- Discard a device (patch, Pod) = Hävitä (Hävitä patch, Hävitä podi, Podi hävitetty, hävittää podin).
  Hylkää only for a dialog, a change, a suggestion or a command (Hylätäänkö muutokset?, komento hylätään).
- infusion site / CGM site = pistokohta (not infuusiokohta); site rotation = pistokohtien kierto;
  Pump Sites = Pumpun pistokohdat; CGM Sites = CGM-pistokohdat; site location = pistokohdan sijainti.
- Percent: space before the sign, also in format strings: "100 %", "%1$d %%", "%1$.2f %%".
- COB / IOB in capitals. Wear complication names that stay English keep "CoB", "IoB" (BR, CoB & IoB).
- A label quoted inside a sentence must be the exact Finnish label of that button or setting. Quotes ”...”;
  Carelevo texts use [Label] like the English.
- Imperative action labels that are put into a wrapper sentence go in quotes:
  Toiminto ”%1$s” ei onnistunut. (clientcontrol_action_* inside clientcontrol_pending_*_format)

### Terms (where parts disagreed, this one won)
- graph = kuvaaja (Lisää kuvaaja, Kuvaaja N, VS-kuvaaja, Glukoosikuvaaja); chart (AGP, TIR bar) = kaavio
- hard limit = ehdoton raja, pl. ehdottomat rajat (not kiinteä raja)
- pump base (Medtrum) = pumppuyksikkö (the wiki uses it; not pohjaosa)
- follow-up scene = jatkotilanne; chained scene = ketjutettu tilanne
- User Entries = käyttäjän merkinnät (not käyttäjämerkinnät); user entry = käyttäjän merkintä
- cloud storage = pilvitallennus (pilvitallennukseen); not pilvitallennustila
- Constraint applied! = Rajoitusta sovellettu!; constraints = rajoitukset
- pump screen (Omnipod) = pumppunäkymä
- Show Ago = Näytä lukeman ikä (phone and watch)
- Snooze = Torkuta (button and in sentences); snooze (noun) = torkku
- insulin vial = insuliinipullo; syringe = ruisku; plunger = mäntä
- Cancel pairing (button) = Peru pariksi yhdistäminen; Pair with master = Yhdistä pariksi masterin kanssa
- Activate profile = Aktivoi profiili; Verify (exam) = Tarkista (VERIFY = TARKISTA); Setup (Open Humans) = Määritä
- Gradually increase notification volume = Lisää ilmoituksen äänenvoimakkuutta vähitellen
- Stop (bolus progress button) = Lopeta; STOP PRESSED = LOPETA-PAINIKETTA PAINETTU
- Activate Pod / Deactivate Pod = Aktivoi podi / Deaktivoi podi
- Activate Patch = Aktivoi patch (eopatch, Medtrum); Carelevo uses Ota patch käyttöön / patchin käyttöönotto
- Deactivate Patch = Poista patch käytöstä (eopatch, Medtrum, Carelevo)
- Discard Patch = Hävitä patch
- square bolus = jatkettu bolus; dual / combo / multiwave bolus = yhdistelmäbolus (Insight: monivaiheinen bolus)
- 7d / 30d = 7 pv / 30 pv; w / d / h = vk / pv / h
- beep = piippaus (pod sound); beep (alarm setting) = äänimerkki
- firmware = laiteohjelmisto; serial number = sarjanumero; handshake = kättely; timeout = aikakatkaisu
- hardened mode = kovennettu tila (best effort); simple mode = yksinkertainen tila
- Authorized clients = Valtuutetut clientit; Read-only / Meals / Caregiver / Admin = Vain luku / Ateriat / Omainen / Ylläpitäjä
- preset = esiasetus; template (scene) = pohja; announcement = tiedote
- bolus advisor = bolusneuvoja; base basal rate = perusbasaalitaso; heart rate = syke
- Data Layer Foreground Service Channel (Wear channel name) stays English: the code sets it in English.

### Open for a native reviewer
- Deactivate is "Deaktivoi" for the Pod but "Poista käytöstä" for patches. Both are used in many strings.
- Carelevo activation is "Ota patch käyttöön", the other patches "Aktivoi patch".
- "client" as a Finnish loanword (clientien, clienteilta) vs a pure Finnish word.
- Discard (core key `discard`) stays "Hylkää": the same key is used for the patch (EOPatch, Medtrum)
  and for the "unsaved changes" dialog (profile editor, insulin settings). "Hävitä" for the patch
  button needs a separate key in the code.

### Last round (app labels and page titles)
- Exit (main menu, and the Insight pair wizard) = Poistu (not Lopeta). Stop buttons stay Lopeta.
- Cycle (Statistics tab) = Kierto (as Kierron siirtymä, Yksittäiset kierrot); not Sykli
- Calculation (bolus wizard header, phone and watch) = Laskelma
- Bolus speed = Bolusnopeus (Diaconn too)
- AAPS BG graph (widget) = AAPS-VS-kuvaaja
- Autotune: Tune days = Säätöpäivät; Select profile to tune = Valitse säädettävä profiili; tune = säätää (not virittää)
- Omnipod "Setup in progress" = Käyttöönotto käynnissä (not Asennus: that reads like app install)
- Setup Wizard (prose) = ohjattu käyttöönotto (app nav_setupwizard); no "Setup Wizard" in Finnish text
- QuickLaunch (prose) = pikatoimintopalkki; Configure QuickLaunch = Määritä pikatoiminnot
- Easy mode (Dana pump menu) stays English: it is the name on the pump
- Overview: the app has no label for it now; prose word = yleisnäkymä

### Page titles (H1; a link text that names the page uses the same words)
- Completing the Objectives = Tehtävien suorittaminen
- AAPS Setup Wizard = AAPS:n ohjattu käyttöönotto (short: Ohjattu käyttöönotto)
- QuickWizards (one-tap boluses) = Pikalaskurit (yhden napautuksen bolukset)
- QuickLaunch (overview quick-action toolbar) = Pikatoiminnot (yleisnäkymän pikatoimintopalkki); QuickLaunch toolbar = Pikatoimintopalkki
- Scenes (situation presets) = Tilanteet (tilanteiden esiasetukset)
- Global search = Yleinen haku
- Set up AAPS on your Wear OS watch = AAPS:n määrittäminen Wear OS -kelloon
- Building the Wear AAPS app = Wear AAPS -sovelluksen rakentaminen
- Smoothing blood glucose data = Verensokeritietojen tasoitus
- General CGM recommendations = Yleisiä CGM-suosituksia
- How to configure a Huawei phone = Huawei-puhelimen määrittäminen
- Useful resources to read before you start = Hyödyllistä luettavaa ennen aloittamista
- Creating and restoring back-ups = Varmuuskopioiden luominen ja palauttaminen
- For Clinicians – ... = Terveydenhuollon ammattilaisille – ... (not Lääkäreille)
- A link text may be short only where the English link text is short.

## Added 2026-11-29 (review of unapproved wiki strings)
Pairing, alert/warning, site, upload, prime, discard, patch activation, main screen, build (verb),
caregiver and clock times were already above; only new details are listed here.

### Devices and pairing
- pairing (Android / phone Bluetooth, ADB wireless debugging) = pariliitos; pairing request = pariliitospyyntö; Bluetooth pairing request = Bluetooth-pariliitospyyntö; pairing code = pariliitoskoodi (parts differed: one used "pyyntö yhdistää laitteet pariksi"; chose pariliitospyyntö, the Android word). AAPS pump pairing stays pariksi yhdistäminen.
- Silence (pod alerts) = hiljentää / hiljentäminen (app "Hiljennä hälytykset"); not vaientaa
- Reset alarms (Medtrum) = Nollaa hälytykset (app); prose hälytysten nollaaminen; not kuittaaminen
- Deactivate patch (heading) = Patchin käytöstä poistaminen; Deactivation complete = Käytöstä poisto valmis
- Fill/Prime standard insulin amounts (old v3) = Esitäytön/täytön vakiomäärät
- cartridge (Accu-Chek Combo) = ampulli (Roche's word); driver text keeps säiliö
- Combo screen: alert (W) = hälytys; warning (Wx) = varoitus; error (Ex) = virhe; alert dialog = hälytysikkuna; error state = virhetila
- applicator (CGM sensor) = asetin
- uncertain (Omnipod marker) = (epävarma) (app omnipod_common_uncertain)
- Simple view (Medtronic battery type) = yksinkertainen näkymä (app medtronic_pump_battery_no)
- Min. / Max. recovery duration [s] (Insight) = Palautuksen vähimmäiskesto / enimmäiskesto [s] (app)
- State or Action (Omnipod history column) = Tila tai toiminto (no app label)
- Pump unreachable (alert) = Pumppu ei ole tavoitettavissa (app pump_unreachable); limit setting = Pumpun yhteyskatkon raja; prose: pumpun yhteyskatkon hälytys
- Virtual pump = Virtuaalipumppu (app); Random BG = Satunnainen verensokeri (app)
- Notification Reader (BG source) = Ilmoitusten lukija (app notification_reader)
- Advanced Settings (DASH) = Lisäasetukset (app)

### Upload
- upload to Nightscout / Tidepool / the cloud = lähettää (lähettää pilvipalveluun); upload to Google Drive = ladata Driveen (Google Drive's own Finnish word)

### Build
- build (noun) = rakentaminen; one build run = rakennuskerta; build error = rakennusvirhe; docs build = dokumentaation rakentaminen; "full AAPS build" (the app) = versio; self-built app = itse rakennettu sovellus
- Parts differed on one GitHub run: "build-ajo" (kept on some AAPS Builder pages) vs "rakennuskerta"; chose rakennuskerta (glossary uses rakentaa). Pages with build-ajo: fix in the consistency pass.

### Screens and labels
- Communication (Config Builder / setup wizard) = Viestintä (app configbuilder_sync)
- Full synchronization = Täysi synkronointi (app full_sync)
- Receive options (NSClient) = Vastaanota-asetukset; Receive … from NS = Vastaanota … NS:stä (app); Alarm options = Hälytysasetukset (app); Connection settings = Yhteysasetukset (app)
- Data Choices = Tietovalinnat (app)
- About (main menu) = Tietoja (app nav_about); About dialog = Tietoja-ikkuna
- Profile screen = profiilinäkymä; Activate screen (profile) = Aktivoi profiili -näkymä
- Revert (TT preset button) = Palauta; Activity TT / Eating soon TT = Aktiivisuus-TT / Ateria pian -TT
- hypo temp target = hypon tilapäinen tavoite (app hypott_label)
- Default profile (Profile helper) = oletusprofiili (app); TDD Total = TDD yhteensä (app)
- Carbs required (heading) = Hiilihydraattitarve (app: Hiilihydraattitarpeen raja); Carb time = Hiilihydraattien aika (app)
- Set alarm (heading) = Hälytyksen asettaminen (button: Aseta hälytys)
- LOW / HIGH marks = alaraja / yläraja (app low_mark, high_mark)
- Glucose Pentagon (CGP) = Glukoosiviisikulmio (CGP) (app cgp_title)
- Missing (Autotune column) = Puuttuu (app); Engineering mode = Engineering-tila (app)
- Bolus Progress = Boluksen eteneminen (app); Insulin settings = Insuliiniasetukset (app); Insulin nickname (label) = Insuliinin lempinimi
- Smoothing table columns: Exponential / Average = Eksponentiaalinen / Keskiarvo
- Permissions Required = Käyttöoikeuksia tarvitaan; Notification Access = Ilmoitusten käyttöoikeus (app)
- DynISF: Insulin Divisor = Insuliinijakaja; Adjustment Factor = säätökerroin (app: DynamicISF-säätökerroin); Static ISF = Kiinteä ISF; Future ISF = Future ISF (tuleva ISF)
- AutoISF Weights = Painokertoimet (app titles use "-paino")
- SMB "always" settings = SMB:n ”aina”-asetukset
- Pregnant (patient type) = Raskaus (app pregnant)
- Global search result types: Preference category = Asetusluokka; Preference = Asetus; Plugin = Lisäosa
- Power-user shortcuts = Oikoteitä kokeneille käyttäjille
- Unattended settings exports = Asetusten automaattinen vienti (app label; parts used "Automaattiset (asetusten) viennit", chose the app label)
- treatment note = hoidon muistiinpano
- Site rotation: View mode / Edit mode = katselutila / muokkaustila (no app label)
- Master unreachable banner = Masteriin ei saada yhteyttä. (app master_offline_banner)
- Running dev version = Käytössä dev-versio (app)
- Ongoing status (notification channel) = Jatkuva tila (app); All AAPS notifications (Android) = Kaikki AAPS-ilmoitukset
- Not an admin token = Ei admin-käyttötunniste; Nightscout only (QR way) = QR-koodi: vain Nightscout (app)
- Authenticator labels: Reset Authenticators = Nollaa todennussovellukset; Test One-Time-Password = Testaa kertakäyttöistä salasanaa; Scan code to setup AAPS OTP codes = Skannaa koodi AAPS:n OTP-koodien määrittämiseksi; authenticator code = todennussovelluksen koodi
- External Companion Apps = Ulkoiset kumppanisovellukset (app); companion app (watch, prose) = oheissovellus
- widgets (prose): glucose circle = glukoosiympyrä; AAPS Small = pieni widget; Compact = tiivis widget; BG graph = VS-kuvaaja-widget
- watchface slots: Left / Centre / Right / Bottom / Top-left / Top-right = Vasemmalla / Keskellä / Oikealla / Alhaalla / Ylhäällä vasemmalla / Ylhäällä oikealla
- Open Humans: WiFi only = Vain WiFi; Charging only = Vain latauksen aikana; Welcome = Tervetuloa; Consent = Suostumus
- old v3: Skin = Teema; Treatment safety = Hoidon turvallisuus (no app label); v3 tabs Overview, Actions, Treatments, Food = Yleisnäkymä, Toiminnot, Hoidot, Ruoka
- "Basal rate is not compatible with the current pump" = ”Basaalitaso ei sovi nykyiselle pumpulle” (app)

### Objectives
- Objective N in prose = tehtävä N with case endings (tehtävässä 6, tehtävän 7, tehtävää 3); not "Objective 6 -tehtävässä"
- Objective headings = the app objectives_*_objective text with "Tehtävä N:" in front
- tasks inside an objective = osatehtävät (Tehtävän 2 osatehtävät)

### Android and other tools
- Do Not Disturb = Älä häiritse (Älä häiritse -tilassa); USB debugging = USB-virheenkorjaus
- Android system labels: translated since 2026-11-29, see "Android menu names" at the end (was: kept English)
- SMS replies quoted in the wiki = the Finnish app text (the reply comes in the phone language)
- "cleaning" apps = ”siivous”-sovellukset

### Page titles and style
- Release notes (H1) = Julkaisutiedot; toctree "AAPS Release Notes" = AAPS:n julkaisutiedot
- Where can I get help? = Mistä saan apua?
- Remote control of AAPS = AAPS:n etäohjaus; Following AAPS = AAPS:n seuranta
- About AAPSClient, AAPSClient2 and AAPSClient3 = Tietoa AAPSClient-, AAPSClient2- ja AAPSClient3-sovelluksista
- quoted multi-word label + word = space + hyphen: ”Edit file” -välilehti, ”Edit in GitHub” -linkki

Open (native speaker to check):
- one build run: rakennuskerta (chosen) vs build-ajo (some AAPS Builder pages)
- companion app: oheissovellus (wiki prose) vs kumppanisovellus (app label) - two words for one thing
- input profile (Autotune): syöteprofiili in prose, but the app button is "Päivitä lähtöprofiili"
- target chip (main screen) = tavoitepainike (no app label, best effort)
- activity (Wear main menu entry) = näkymä; the glossary uses näkymä for "screen"

## Android menu names (2026-11-29)
Android and Google system menus, buttons and paths are translated with the usual Android wording of this language, the same word everywhere. Not checked on a real phone yet.
- See all apps (Android menu) = Näytä kaikki sovellukset (not checked on a phone)
- App info (Android menu) = Sovelluksen tiedot (not checked on a phone)
- Force stop (Android button) = Pakota lopetus (not checked on a phone)
- Storage (Android app info) = Tallennustila (not checked on a phone)
- Clear cache (Android button) = Tyhjennä välimuisti (not checked on a phone)
- Uninstall (Android button) = Poista asennus (not checked on a phone)
- Battery (Android app info) = Akku (not checked on a phone)
- App battery usage (Android menu) = Sovelluksen akunkäyttö (not checked on a phone)
- Unrestricted (Android battery option) = Rajoittamaton (not checked on a phone)
- Not optimized (old Android battery option) = Ei optimoitu (not checked on a phone)
- Allow background usage (Android setting) = Salli taustakäyttö (not checked on a phone)
- Special access > Battery optimization (Huawei menu) = Erikoiskäyttö > Akun optimointi (not checked on a phone)
- Allow restricted settings (Android menu) = Salli rajoitetut asetukset (not checked on a phone)
- Allow notification access (Android switch) = Salli ilmoitusten käyttöoikeus (not checked on a phone)
- Controlled by Restricted Setting (Android note) = Rajoitetun asetuksen hallitsema (not checked on a phone)
- Forget (Android Bluetooth device) = Unohda (not checked on a phone)
- Location (Android permission) = Sijainti (not checked on a phone)
- Allow all the time (Android location permission) = Salli aina (not checked on a phone)
- Nearby devices (Android permission) = Lähellä olevat laitteet (not checked on a phone)
- System app (Android) = järjestelmäsovellus (not checked on a phone)
- Apps > AAPS > Permissions (Android menu) = Sovellukset > AAPS > Luvat (not checked on a phone)
- Allow from this source (Android setting) = Salli tästä lähteestä (not checked on a phone)
- Developer options (Android menu) = Kehittäjäasetukset (not checked on a phone)
- Wireless debugging (Android menu) = Langaton virheenkorjaus (not checked on a phone)
- Build number (Android / Wear OS) = Koontiversion numero (not checked on a phone)

## Added 2026-12-25

- Resistant +x% (chip) = Resistentti +%1$d %%
- Sensitive −x% (chip) = Herkkä −%1$d %%
- Ends (scene) = Päättyy
- Ongoing (one-off scene, always has an end) = Käynnissä oleva
- slow absorption = hidas imeytyminen
- Liquor = Väkevä alkoholi
- Load target from = Lataa tavoite lähteestä
- Status lights settings = Tilavalojen asetukset
- Compatible phones (wiki page title) = Yhteensopivat puhelimet
- Food is shared through Nightscout (wiki heading) = Ruoka jaetaan Nightscoutin kautta
- Overview watchface = Yleisnäkymäkellotaulu
- Glucose circle (watch) = Glukoosiympyrä
- Insulin now (watch) = Insuliini nyt
- %1$s copy %2$d = %1$s kopio %2$d
