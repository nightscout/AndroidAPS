# Irish glossary (Gaeilge, Crowdin language ga-IE)

People dose insulin with this text. The exact meaning is more important than good style.
Sources: tearma.ie (T) and focloir.ie (F), then the old 2.8-3.2 translation. The old translation has
many errors: where it differs from this file, this file wins. Made 2026-12-25, no native proofread yet.

## 1. Style rules

- An Caighdeán Oifigiúil. Short, simple sentences. Always write the fadas (á é í ó ú), also in upper case.
- Address the user as **tú** (singular): "do phumpa", "Seiceáil an pumpa". Never "sibh".
  Reports of what happened are impersonal: "Stopadh an bólas", "Níor seachadadh an bólas".
- **Buttons and menu commands: singular imperative.** Save = Sábháil, Cancel = Cuir ar ceal,
  Edit = Cuir in eagar, Delete = Scrios, Start = Tosaigh, Stop = Stop. Not the verbal noun
  ("Cealú", "In eagar" are wrong for a button). For loan verbs both forms look the same: Péireáil,
  Prímeáil, Easpórtáil, Iompórtáil, Uaslódáil, Íoslódáil, Sábháil.
- Work in progress: **Ag + verbal noun**: "Ag nascadh…", "Ag stopadh an bhólais". The noun after it is genitive.
- State: verbal adjective: nasctha, stoptha, cumasaithe, seachadta. "Is lúb díchumasaithe" is wrong;
  write "Tá an lúb díchumasaithe".
- Title or name of a screen, setting or event: noun or verbal noun ("Athrú próifíle", "Calabrú").
- Failure: "Theip ar + definite noun": "Theip ar an gcalabrú". With a placeholder: "%1$s: theip air".
- Negative safety text must be clear: MUST = "Ní mór duit" / "Caithfidh tú"; must not, do not = "Ná …";
  not delivered = "níor seachadadh". Do not turn a negative sentence into a positive one.
- Yes/No buttons are "Tá" / "Níl". So a yes/no question starts with "An bhfuil …":
  "An bhfuil tú cinnte gur mhaith leat an bólas a chur ar ceal?" For a short question with OK/Cancel
  use the imperative: "Díphéireáil an pumpa?"

### Placeholders and mutations
- Never add h, a mutation letter or an ending to a placeholder: no "h%1$s", "%1$sanna".
- Write so that the placeholder needs no mutation. Best: a colon or quotes: "Próifíl: %1$s",
  "Tosaigh an radharc “%1$s”?".
- Safe before a placeholder: ag, agus, nó, go dtí, le haghaidh, mar, is, colon, bracket.
  Avoid before a placeholder: ar, de, do, faoi, ó, roimh, trí, i, an, a, mo, do.
  "for %1$d min" = "ar feadh %1$d min" (no mutation). "after %1$d min" = "tar éis %1$d min".
- Keep every placeholder as it is (%1$s, %2$d, %1$.2f). The order may change, the numbers may not.
- %% stays %%. No space before %: "%1$d%%". Keep \n, \', \", HTML tags and CDATA.
  An Irish apostrophe (b'fhéidir, d'úsáid) must be \' if the English file uses \'.

### Numbers and units
- Decimal **point** (5.5), as in Ireland. Do not write 5,5.
- **Insulin unit = "U"**, never the old "A" (aonad). Reasons: "U" is on the pump, the insulin box, the pod and
  in the other parts of the app; "A" can be read as a word or a different unit; mixed "A" and "U" is a dosing risk.
  Texts with "A", "A/u", "--A" on Crowdin now must be corrected.
- Keep: U, U/h, U/min, g, g/U, mg/dl, mmol/l (mg/dL, mmol/L where the English has it; same upper/lower case as the English), kg, kJ, %, bpm.
- **h, min, m, s, d stay**, also "12h", "24h". Never "u" for uair: "u" looks like the insulin unit.
  Never "n" for minutes. Old "nóim", "A/u", "2u", "12u" are not used. w (week, watch) = scht
- Words in sentences: units (insulin) = aonaid; "2 aonad", hour = uair, minute = nóiméad, day = lá.
- Fixed hour labels: 1 uair, 2 uair, 3 huaire, 4 huaire, 5 huaire, 6 huaire, 10 n-uaire, 12 uair, 24 uair;
  15 nóiméad, 30 nóiméad. (The approved "3 uair", "4 uair", "5 uair" must be corrected.)
- With a changing number and no plural form, use the unit symbol: "%1$d h", "%1$d min".

### Upper case
- Mutation letters stay lower case: hUASMHÉID, bhFUIL, gCUR, dTAISCUMAR, mBÓLAS, an tAM, 7 nAONAD (no hyphen before a capital).
  The h of lenition is upper case in upper case text: BHÓLAS, SHEALADACH.
- Labels: capital letter only on the first word ("Sprioc shealadach"), not on each word.
- Upper case English log labels (user entry list) stay upper case.

## 2. Terms that stay English

- App and service names: AAPS, AAPSClient, AndroidAPS, Nightscout, NSClient, NS, Tidepool, Open Humans, xDrip+, BYODA,
  Dexcom, Glimp, Garmin, Wear, Wear OS, Google Drive, GitHub, Discord, RileyLink, OpenAPS, OAPS, oref1.
- Pumps and insulins: Omnipod, Dash, Eros, Accu-Chek Combo, Insight, Dana, DanaR, Dana-i/RS, Diaconn G8, EOPatch, Medtronic,
  Medtrum, Equil, Carelevo, PDM, Fiasp, Lyumjev, NovoRapid, Humalog. (Virtual Pump = Pumpa fíorúil)
- Abbreviations: SMB, IOB, COB, BG, BGI, ISF, IC, DIA, TBR, TT, TDD, TIR, CGM, APS, AMA, LGS, UAM, HbA1c, GMI, AGP, SD, CV, DST,
  PIN, OTP, SMS, QR, BLE, Bluetooth, WiFi, SSID, URL, API, UTC.
- Function names: Autotune, Autosens, AutoISF, DynamicISF, Dynamic ISF, DYNISF, Careportal, KeepAlive.
- Omnipod **Pod** = Pod (capital P, no mutation, no ending): an Pod, Deactivate Pod = Díghníomhachtaigh an Pod.
- Abbreviations and names get no mutation: "Cumasaigh SMB", "luach BG", "le haghaidh IOB".
- Graph codes: PRED, DEV, DEVSLOPE, ABS, ACT, HR, VSENS stay. URLs stay. SMS commands stay.

## 3. Core terms

Form: English = Irish (gender m/f; genitive; plural).

### Loop
- loop = lúb (f; na lúibe; lúba); the loop = an lúb
- closed loop = lúb dhúnta; open loop = lúb oscailte ("lúb dúnta" is wrong, lúb is feminine)
- low glucose suspend (LGS) = fionraí ag glúcós íseal (LGS); on a small label only LGS
- running mode, operating mode = mód oibriúcháin (mód m; móid; móid); mode = mód
- suspend (verb) = cuir ar fionraí; suspended = ar fionraí; suspension = fionraí
- resume = atosaigh; resumed = atosaithe; resuming = ag atosú
- restart (app, phone, pump) = tosaigh arís
- stop = stop; stopped = stoptha; stopping = ag stopadh. start = tosaigh; started = tosaithe; starting = ag tosú
- disconnect (pump) = dínasc; disconnected = dínasctha; reconnect = athnasc; connect = nasc; connected = nasctha; connection = nasc
  ("Dhícheangal" is wrong)
- Loop removes insulin = Tá an lúb ag laghdú na hinsline (the loop gives less than the profile; never "baint", "scriosadh")
- Loop adds insulin = Tá an lúb ag méadú na hinsline
- enacted = curtha i bhfeidhm; Last Enact = Cur i bhfeidhm deireanach; last run = rith deireanach; run (verb) = rith
- prediction = tuar (m; tuair; tuartha); suggestion = moladh; request = iarratas; requested = iarrtha

### Insulin and dosing
- insulin = inslin (f; insline); dose = dáileog (f; dáileoige; dáileoga)
- bolus = bólas (m; bólais; bólais). Plural is "bólais", not "bólasi"
- extended bolus = bólas fadaimsire (T); normal bolus = gnáthbhólas; square bolus = bólas cearnach
- combo / dual / multiwave bolus = comhbhólas (T)
- superbolus = sárbhólas; correction bolus = bólas ceartúcháin; meal bolus = bólas béile; prime bolus = bólas prímeála
- **basal** = always "boinn" after a noun (T: inslin bhoinn). basal insulin = inslin bhoinn; basal rate = ráta boinn (m; ráta boinn; rátaí boinn)
  - Basal alone as a label = Ráta boinn (for a rate) or Inslin bhoinn (for an amount). Basals = Rátaí boinn
  - base basal rate = bunráta boinn; BAS = BOINN. Do not use the old "Bunaidh", "Bunaidhi".
- temp basal, temporary basal rate = ráta boinn sealadach (TBR). Tight label: TBR
- basal IOB = IOB boinn; bolus IOB = IOB bólais
- carbs, carbohydrates = carbaihiodráití (pl; same form in genitive). Tight label or watch only: "Carb."
  Do not use "Carbí": it is not an Irish word. extended carbs = carbaihiodráití fadaimsire; eCarbs = eCarbs
- blood glucose = glúcós fola (m; glúcóis fola); glucose = glúcós ("Glúcóis" is the genitive only); BG = BG
- target = sprioc (f; sprice; spriocanna); the target = an sprioc. Not "cuspóir" (= objective)
- temp target = sprioc shealadach (TT); pl. spriocanna sealadacha; low / high target = sprioc íseal / sprioc ard
- profile = próifíl (f; próifíle; próifílí); profile switch = athrú próifíle; switch profile (verb) = athraigh an phróifíl
- profile edit = eagarthóireacht ar an bpróifíl (not "athrú próifíle")
- percentage = céatadán (m; céatadáin); percent = faoin gcéad in text, "Céatadán" as a label
- sensitivity = íogaireacht (f; íogaireachta); sensitive = íogair; resistance = frithsheasmhacht (f); resistant = frithsheasmhach
- insulin sensitivity factor (ISF) = fachtóir íogaireachta insline (T); IC ratio = cóimheas inslin–carbaihiodráit (IC)
- DIA = fad gníomhaíochta na hinsline (DIA); peak = buaic (f; buaice); peak time = am buaice
- Insulin On Board = inslin ghníomhach (IOB); Carbs On Board = carbaihiodráití gan ionsú (COB); absorption = ionsú
- total daily dose = dáileog iomlán laethúil (TDD); concentration = tiúchan (m; tiúchana)
- hypo, hyper: tearma.ie has "hipiglicéime" and "hipirglicéime". One letter differs, so it is easy to confuse them.
  Label: **Hypo**, **Hyper**. In a sentence: "hipiglicéime (glúcós íseal)", "hipirglicéime (glúcós ard)".
- correction = ceartú (m; ceartúcháin); the old "Cear" is not used
- constraint = srian (m; sriain; srianta); hard limit = teorainn dhocht; limit = teorainn (f; teorann; teorainneacha)
- maximum = uas- / uasta; minimum = íos- / íosta; max bolus = bólas uasta; max basal = ráta boinn uasta; max IOB = IOB uasta
- increase = méadaigh; decrease, reduce = laghdaigh; exceed = sáraigh; above = os cionn; below = faoi bhun
- treatment = cóireáil (f; cóireála; cóireálacha); meal = béile; snack = sneaic; Eating Soon = Ag ithe go luath

### Pump
- pump = pumpa (m4; an phumpa; pumpaí) (T: pumpa insline). Not "Caidéil": wrong form. All old "Caidéil" must be corrected.
- patch = paiste (m4; an phaiste; paistí); patch pump = pumpa paiste; pod = Pod
- reservoir = taiscumar (m; taiscumair) (T, medical); cartridge = cartús (m; cartúis)
- battery = ceallra (m4; an cheallra; ceallraí). Singular is "ceallra"
- cannula = cannúl (m; cannúil; cannúil); needle = snáthaid (f; snáthaide); tube = feadán (m; feadáin)
- infusion set = foireann insilte (f); infusion = insileadh (m; insilte); injection = instealladh
- site = suíomh insilte (m; suímh; suíomhanna); site change = athrú suímh; site rotation = uainíocht suíomhanna
- prime = prímeáil; priming = ag prímeáil; fill = líon; filling = ag líonadh; refill (history) = athlíonadh; rewind = cúlchasadh
- deliver = seachaid; delivery = seachadadh (m; seachadta); delivered = seachadta; delivering = ag seachadadh
- occlusion = oclúid (f; oclúide) (T); blockage, injection blocked = bacainn; blocked = blocáilte
- insert (cannula, cartridge) = cuir isteach; attach = ceangail; detach = dícheangail; retract = tarraing siar
- pair (verb) / pairing = péireáil (T); paired = péireáilte; unpair = díphéireáil; pairing info = sonraí péireála
- activate = gníomhachtaigh; activation = gníomhachtú; active = gníomhach; deactivate = díghníomhachtaigh; inactive = neamhghníomhach
- discard a used pod or patch = caith amach; discard changes in a form = cuileáil
- expire(d) = as feidhm; expiration = dul as feidhm; initialize = túsaigh; initializing = ag túsú; initialized = túsaithe
- beep = bíp; vibrate = crith; firmware = dochtearraí; serial number = sraithuimhir; command = ordú (m; ordaithe; orduithe)
- pump history = stair an phumpa; status = stádas; state = staid

### CGM
- sensor = braiteoir (m; braiteora; braiteoirí); sensor change = athrú braiteora; calibration = calabrú (m); calibrate = calabraigh
- reading = léamh (m; léimh; léamha); smoothing = smúdáil; noisy = torannach; trend = treocht (f; treochta); delta = deilte
- deviation = diallas (m; diallais; diallais); falling = ag titim; rising = ag ardú; stable = cobhsaí; slowly = go mall; rapidly = go tapa

### App
- objective = cuspóir (m; cuspóra; cuspóirí); exam = scrúdú; hint = leid
- automation = uathoibriú (m; uathoibrithe); rule = riail (f; rialach; rialacha); condition = coinníoll (m; coinníll; coinníollacha)
- trigger = truicear (m; truicir; truicir) (T); action = gníomh (m; gnímh; gníomhartha)
- activity (sport) and insulin activity = gníomhaíocht (f); exercise = aclaíocht (f)
- scene = radharc (m; radhairc; radhairc); follow-up scene = radharc leantach; end a scene = cuir deireadh leis an radharc
- preset = réamhrogha (f; réamhroghanna); default = réamhshocrú (T), adjective réamhshocraithe. Do not mix them
- master, main phone = príomhfhón (m; an phríomhfhóin); client = cliant (m; cliaint; cliaint); authorized = údaraithe
- remote control = cianrialú; client control = rialú ó chliant; caregiver = cúramóir; patient = othar; role = ról
- watch = uaireadóir (m; uaireadóra); watchface = aghaidh uaireadóra (f; aghaidheanna uaireadóra); custom watchface = aghaidh uaireadóra shaincheaptha
- complication (watch) = breisghné (f4; breisghnéithe); first use in a long text: "breisghné (complication)"
- tile = tíl (f; tíle; tíleanna); widget = giuirléid (f) (T); icon = deilbhín; graph = graf (m; graif; graif)
- notification = fógra (m; fógraí); announcement = fógairt (f); reminder = meabhrúchán (m; meabhrúcháin)
- alarm = aláram (m; aláraim; aláraim); alert = foláireamh (m; foláirimh; foláirimh); warning = rabhadh (m; rabhaidh; rabhaidh)
  Do not translate alerts as "aláraim"
- error = earráid (f; earráide; earráidí); failed = "Theip air" / "Theip ar an …"; urgent = práinneach; critical = criticiúil; fault = fabht
- settings = socruithe; preferences = sainroghanna; configuration = cumraíocht (f); option = rogha
- plugin = breiseán (m; breiseáin; breiseáin) (T); sync = sioncronaigh / sioncronú; upload = uaslódáil; uploader = uaslódálaí; download = íoslódáil
- import = iompórtáil; export = easpórtáil; backup = cúltaca; file = comhad; directory, folder = fillteán; database = bunachar sonraí
- bolus wizard, bolus calculator = áireamhán bólais; calculator = áireamhán; Quick Wizard = Mear-áireamhán; Setup Wizard = Treoraí socraithe
- bolus advisor = comhairleoir bólais; overview = forbhreathnú; maintenance = cothabháil; statistics = staitisticí; history = stair (f; staire)
- user entry = iontráil úsáideora; user entries = iontrálacha úsáideora; entry = iontráil; record = taifead; log (noun) = loga (m4; logaí); log (verb) = logáil
- password = pasfhocal; master password = príomhphasfhocal; protection = cosaint; permission = cead; token = ceadchomhartha; encryption = criptiú
- phone = fón; device = gléas (m; gléis; gléasanna); app = aip (f; aipe); screen = scáileán; button = cnaipe
- location = suíomh (map place; for the body write "suíomh insilte"); duration = fad (m); time = am (m; ama); timeshift = aistriú ama

### Pairs that must not be mixed (safety)
- target = sprioc / objective = cuspóir
- suspend = cuir ar fionraí / stop = stop / disconnect = dínasc / disable = díchumasaigh / cancel = cuir ar ceal
- bolus rate or amount "bólas" / basal "boinn"
- low = íseal / high = ard; above = os cionn / below = faoi bhun; increase = méadaigh / decrease = laghdaigh
- delivered = seachadta / requested = iarrtha / remaining = fágtha
- remove a record or needle = bain amach / delete = scrios / the loop removes insulin = laghdú

## 4. Labels used 2 times or more

### Buttons and general
- OK = OK; Cancel = Cuir ar ceal; Close = Dún; Confirm = Deimhnigh; Confirmation = Deimhniú; Yes = Tá; No = Níl
- Save = Sábháil; Edit = Cuir in eagar; Delete = Scrios; Remove = Bain amach; Add = Cuir leis; Clear = Glan; Apply = Cuir i bhfeidhm
- Next = Ar aghaidh; Back, Go back = Siar; Previous = Roimhe seo; Proceed = Lean ar aghaidh; Skip = Scipeáil; Finish = Críochnaigh
- Done = Déanta; Exit = Scoir; Retry, Try again = Bain triail eile as; Refresh = Athnuaigh; Reset = Athshocraigh
- Discard (changes) = Cuileáil; Discard (used pod or patch; discard_device, patch_forced_discard) = Caith amach; Dismiss = Dún
- Change (button) = Athraigh; Change (noun) = Athrú; Set (button) = Socraigh; Select = Roghnaigh; Search = Cuardaigh
- Start = Tosaigh; Stop = Stop; Suspend = Cuir ar fionraí; Resume = Atosaigh; Activate = Gníomhachtaigh; Activation = Gníomhachtú
- Pair = Péireáil; Unpair = Díphéireáil; Start pairing = Tosaigh an phéireáil; Cancel pairing = Cuir an phéireáil ar ceal
- Pairing successful! = D\'éirigh leis an bpéireáil!; Reset pairing information? = Athshocraigh na sonraí péireála?
- Request = Iarratas; Grant = Tabhair cead; Logout = Logáil amach; Permissions = Ceadanna
- Mute = Múch an fhuaim; Silence, Silence alarm = Ciúnaigh, Ciúnaigh an t-aláram; Silence Alerts = Ciúnaigh na foláirimh
- Snooze = Cuir ar suan; Snooze 15m = Cuir ar suan 15m; Vibrate = Crith; Sound = Fuaim; Both = An dá cheann; Set alarm = Socraigh aláram
- Enabled = Cumasaithe; Disabled = Díchumasaithe; Enable = Cumasaigh; Disable = Díchumasaigh; ON, On = AIR, Air; OFF, Off = AS, As; Auto-Off = Múchadh uathoibríoch
- None, none = Gan aon cheann; All = Gach ceann; Other = Eile; Unknown = Anaithnid; Manual = De láimh; General = Ginearálta
- Active = Gníomhach; Running = Ag rith; Paused = Ar sos; Stopped = Stoptha; Suspended = Ar fionraí; Expired = As feidhm; Ready = Réidh
- Connected = Nasctha; Disconnected = Dínasctha; Not initialized = Gan túsú; Read-only = Léamh amháin; Local = Logánta; Cloud = Néal
- Initializing… = Ag túsú…; Loading… = Ag lódáil…; Waiting for pump… = Ag fanacht leis an bpumpa…; Waking up = Ag dúiseacht
- Success = D\'éirigh leis; Error = Earráid; Warning = Rabhadh; Alarm = Aláram; Alarms = Aláraim; Alerts = Foláirimh; Notifications = Fógraí
- Status = Stádas; Status: = Stádas:; Settings = Socruithe; AAPS Settings = Socruithe AAPS; Settings Export = Easpórtáil socruithe; Configurations = Cumraíochtaí
- AAPS directory = Fillteán AAPS; Nightscout URL = URL Nightscout; WiFi SSID = SSID WiFi; SMS = SMS; Bluetooth address = Seoladh Bluetooth
- Statistics = Staitisticí; History browser = Brabhsálaí staire; User entry = Iontráil úsáideora; Icon = Deilbhín; Prerequisites = Réamhriachtanais
- Wrong password = Pasfhocal mícheart; Master password = Príomhphasfhocal; Reset Authenticators = Athshocraigh na fíordheimhnitheoirí
- Authorized clients = Cliaint údaraithe; Pair with master = Péireáil leis an bpríomhfhón
- Now = Anois; Today = Inniu; days = lá; Time range = Raon ama; Location = Suíomh; Duration = Fad; Note = Nóta; Event type = Cineál imeachta
- Low = Íseal; High = Ard; Average = Meán; Total = Iomlán; Subtotal = Fo-iomlán; Correction = Ceartú; Calculation = Ríomh; Units = Aonaid
- Rate = Ráta; Peak = Buaic; Processing event = Imeacht á phróiseáil; Health = Sláinte; Heart Rate = Ráta croí; Sleep = Codladh; Child = Páiste
- Food = Bia; Alcohol = Alcól; Exercise = Aclaíocht; Activity = Gníomhaíocht; Hypo = Hypo; Time to eat = Am le hithe
- Show invalidated = Taispeáin na cinn neamhbhailí; Hide invalidated = Folaigh na cinn neamhbhailí
- Positive only = Deimhneach amháin; Negative only = Diúltach amháin; hard limit = teorainn dhocht; Requested by user = Iarrtha ag an úsáideoir

### Loop, profile, automation
- Loop = Lúb; Loop status = Stádas na lúibe; Loop suspended = Lúb ar fionraí; Resume loop = Atosaigh an lúb; LOOP DISABLED = LÚB DÍCHUMASAITHE
- Running mode = Mód oibriúcháin; Last run = Rith deireanach; Last Enact = Cur i bhfeidhm deireanach; APS = APS
- Constraints = Srianta; Constraint applied! = Cuireadh srian i bhfeidhm!; Enable SMB = Cumasaigh SMB; Disable SMB = Díchumasaigh SMB
- Profile = Próifíl; Profile switch = Athrú próifíle; Profile Switches, Profile Switching = Athruithe próifíle; Activate profile = Gníomhachtaigh an phróifíl
- Percentage = Céatadán; Sensitivity = Íogaireacht; Target = Sprioc; Targets = Spriocanna
- Temp Target = Sprioc shealadach; Temporary target value = Luach na sprice sealadaí
- Automation = Uathoibriú; Scene = Radharc; Scenes = Radhairc; Run Autotune = Rith Autotune; Smoothing = Smúdáil

### Glucose and insulin
- Glucose = Glúcós; BG graph = Graf BG; Sensor = Braiteoir; Calibration = Calabrú; No calibration = Gan calabrú
- Log sensor change = Logáil athrú braiteora; Mark sensor change = Marcáil athrú braiteora
- Insulin = Inslin; Select Insulin = Roghnaigh inslin; No insulin required = Níl inslin ag teastáil; Low Insulin = Inslin íseal; Insulin shortage = Easpa insline
- Insulin limit violation = Sárú na teorann insline; Max bolus violation = Sárú an bhólais uasta; Speed error = Earráid luais; Command error = Earráid ordaithe
- Carbs, Carbohydrates = Carbaihiodráití; eCarbs = eCarbs; Treatment = Cóireáil; Quick Wizard = Mear-áireamhán
- Bolus = Bólas; Boluses = Bólais; Superbolus = Sárbhólas; Extended bolus = Bólas fadaimsire; Bolus speed = Luas an bhólais
- Set Bolus = Socraigh bólas; Cancel Bolus = Cuir an bólas ar ceal; CANCEL BOLUS = CUIR AN BÓLAS AR CEAL; Bolus cancelled = Cuireadh an bólas ar ceal; Bolus error = Earráid bhólais
- Basal = Ráta boinn; Basal rate = Ráta boinn; Basals = Rátaí boinn; BAS = BOINN; Base Basal Rate = Bunráta boinn; Basal Hours = Uaireanta boinn
- Temp Basal = Ráta boinn sealadach; Temp Basal Rate = Ráta boinn sealadach

### Pump
- Pump = Pumpa; Pump type = Cineál pumpa; Selected pump = Pumpa roghnaithe; Patch pump = Pumpa paiste
- Pump disconnected = Pumpa dínasctha; Pump suspended = Pumpa ar fionraí; Pump is suspended = Tá an pumpa ar fionraí
- Disconnect pump = Dínasc an pumpa; Reconnect pump = Athnasc an pumpa; Start pump = Tosaigh an pumpa; Stop pump = Stop an pumpa
- Reservoir = Taiscumar; Reservoir level = Leibhéal an taiscumair; Reservoir empty = Taiscumar folamh; Log reservoir change = Logáil athrú taiscumair
- Pump battery = Ceallra an phumpa; Low Battery = Ceallra íseal; Battery empty = Ceallra folamh; Battery shortage = Easpa ceallra; Change battery. = Athraigh an ceallra.
- Change cartridge. = Athraigh an cartús.; Cannula = Cannúl; Insert Cannula = Cuir an cannúl isteach; Prime cannula = Prímeáil an cannúl; Insert Needle = Cuir an tsnáthaid isteach
- Prime = Prímeáil; Priming = Ag prímeáil; Fill = Líon; Prime/Fill = Prímeáil/Líon; Occlusion = Oclúid
- Resume delivery = Atosaigh an seachadadh; Start Insulin = Tosaigh an inslin; Mechanical error = Earráid mheicniúil
- Activate Patch = Gníomhachtaigh an paiste; Deactivate Patch = Díghníomhachtaigh an paiste; Discard Patch = Caith amach an paiste; Apply Patch = Cuir an paiste ort; Patch Error = Earráid phaiste
- Deactivate Pod = Díghníomhachtaigh an Pod; Discard Pod = Caith amach an Pod; Initialize Pod = Túsaigh an Pod; Play Test Beep = Seinn bíp thástála
- Safety Check = Seiceáil sábháilteachta; High/Low Temperature = Teocht ard/íseal; Connection lost = Cailleadh an nasc; BLE Not Connected = BLE gan nascadh
- Check pump status. = Seiceáil stádas an phumpa.; Contact Accu-Chek support. = Téigh i dteagmháil le tacaíocht Accu-Chek.
- Reset RileyLink = Athshocraigh RileyLink; Large time difference = Difríocht mhór ama

### Pump commands and progress
- Get = Léigh: Get Settings = Léigh na socruithe; Get Basal Profile = Léigh an phróifíl boinn; Get Temporary Basal = Léigh an ráta boinn sealadach
- Get Remaining Insulin = Léigh an inslin atá fágtha; Get Battery Status = Léigh stádas an cheallra
- Set Basal Profile = Socraigh an phróifíl boinn; Set Temporary Basal = Socraigh ráta boinn sealadach; Set Time, Set time = Socraigh an t-am
- Cancel Temporary Basal = Cuir an ráta boinn sealadach ar ceal
- Getting bolus status = Ag léamh stádas an bhólais; Getting pump status = Ag léamh stádas an phumpa; Getting pump settings = Ag léamh socruithe an phumpa; Getting pump time = Ag léamh am an phumpa
- Starting bolus delivery = Ag tosú an bhólais; Updating basal rates = Ag nuashonrú na rátaí boinn
- Setting temp basal = Ag socrú an ráta boinn shealadaigh; Stopping temp basal = Ag stopadh an ráta boinn shealadaigh
- Setting extended bolus = Ag socrú an bhólais fadaimsire; Stopping extended bolus = Ag stopadh an bhólais fadaimsire

### Watch "Show …" settings: Taispeáin + noun
- Show IOB / COB / BG / BGI = Taispeáin IOB / COB / BG / BGI; Show detailed IOB = Taispeáin IOB mionsonraithe
- Show Delta = Taispeáin deilte; Show detailed Delta = Taispeáin deilte mhionsonraithe; Show AvgDelta = Taispeáin meándeilte
- Show Reservoir Level = Taispeáin leibhéal an taiscumair; Show Phone Battery = Taispeáin ceallra an fhóin; Show Rig Battery = Taispeáin ceallra an uaslódálaí
- Show Basal Rate = Taispeáin an ráta boinn; Show Loop Status = Taispeáin stádas na lúibe; Show Direction Arrow = Taispeáin an treo-shaighead
- Show Ago = Taispeáin an t-am ó shin; Show Week number = Taispeáin uimhir na seachtaine; Show Date = Taispeáin an dáta; Select Arrow = Roghnaigh saighead

### User entry log (upper case)
- X REMOVED = X: BAINTE AMACH; X CHANGED = X: ATHRAITHE; X UPDATED = X: NUASHONRAITHE; X ACTIVATED = X: GNÍOMHACHTAITHE; X STARTED = X: TOSAITHE

## 5. Plurals

Irish categories: one = 1, two = 2, few = 3-6, many = 7-10, other = the rest. After a number the noun is singular;
uair changes: 3 huaire, 7 n-uaire, 11 uair. lá and nóiméad do not change.

| id | key | one | two | few | many | other |
|---|---|---|---|---|---|---|
| 194909 | omnipod_common_minutes | %1$d nóiméad | same | same | same | same |
| 194911 | omnipod_common_hours | %1$d uair | %1$d uair | %1$d huaire | %1$d n-uaire | %1$d uair |
| 194913 | omnipod_common_days | %1$d lá | same | same | same | same |
| 194915 | omnipod_common_pod_alerts | Foláireamh Pod: %1$s | Foláirimh Pod: %1$s | as two | as two | as two |
| 208841 | plurals_day_hour_ago | %1$s lá %2$s h ó shin | same | same | same | same |
| 208843 | plurals_hour_ago | %1$s uair ó shin | %1$s uair ó shin | %1$s huaire ó shin | %1$s n-uaire ó shin | %1$s uair ó shin |
| 208845 | plurals_minute_ago | nóiméad ó shin | %1$s nóiméad ó shin | as two | as two | as two |
| 211671 | days | %1$d lá | same | same | same | same |
| 211673 | hours | %1$d uair | %1$d uair | %1$d huaire | %1$d n-uaire | %1$d uair |
| 211675 | minutes | %1$d nóiméad | same | same | same | same |

208841: the plural form follows the days only, so the hours use the symbol "h", which is correct for every number.

## 6. For a native reader to check

- pumpa (tearma.ie, medical) and not caidéal; boinn for basal, and BOINN for the short label BAS
- carbaihiodráití is long; is there a short word that people with diabetes really use? ("Carbí" was removed)
- fionraí ag glúcós íseal (LGS); inslin ghníomhach (IOB); carbaihiodráití gan ionsú (COB)
- réamhrogha for preset; breisghné for watch complication; radharc for scene; smúdáil for smoothing
- atosaigh (resume) against tosaigh arís (restart); Stop and not Stad
- Air / As for On / Off; Tá / Níl for Yes / No; Gan aon cheann for None
- oclúid: is it clear to a user, or is "bacainn" better?
- bólas cearnach (square bolus); mód oibriúcháin (running mode)
- h and min as symbols in place of "u" and "nóim" (chosen for safety)
