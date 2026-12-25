# Swedish wiki and app glossary (AndroidAPSdocs + AndroidAPS, language sv-SE)

Style (user decision 2026-10-31): simple, clear, modern standard Swedish, short sentences, common words.
Address the reader with "du" (tryck, välj, din telefon), as Swedish software does. Buttons: imperative or noun as Swedish Android apps do.
Text quoted from the app keeps the app's own wording.
Product names, plugin names and abbreviations stay in Latin letters as in English (AAPS, Nightscout,
xDrip, Tidepool, GitHub, Android Studio, AAPS Builder, Autosens, SMB, CGM) unless the app uses a
local abbreviation (check app_all.json, e.g. for IOB / COB / ISF / IC / TDD / DIA): app words win.
Numbers: decimal comma (5,5 mmol/l), units as the app shows them.
Keep "AAPS" (never "AndroidAPS" unless the source says so).
UI labels: use the app's Swedish string in bold, exactly as on screen. Current Swedish app strings from
Crowdin are in <WORK>/app_all.json ({key,en,tr}); missing ones are being translated now
(<WORK>/app_missing_part*.out.json). If a label looks clearly wrong, use correct Swedish and report it
as APP bug.
Labels of English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays) stay English
in bold; a short Swedish explanation in brackets is fine.
SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (app words win; add decided terms here)
Take loop, bolus, basal, temp basal, extended bolus, temp target, profile, profile switch, carbs,
BG, sensor, pairing, master, client, scene, running mode, QuickWizard from the existing app
(app_all.json). Where the app uses two words for one English term, use the one in more approved
strings and report the other as APP bug.

## Links to other wiki pages
Link text that names another page must use that page's Swedish title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## Added 2026-11-07 (ConfigBuilder rewrite, AAPSClient iOS)
mandatory = obligatoriska; copy icon = kopieringsikonen; address bar = adressfältet
WearOS/WearOsSmartwatch.md = Smartklocka med Wear OS; Custom peak = Egen topp; Pregnant = Gravid
Food (Manage entry) = Matdatabas (approved text; app has both Mat and Matdatabas)
How can I donate? = Hur kan jag skänka pengar? ("Hur kan jag vara med?" is "How do I participate?")
EndOfLife script: visible words translated ("and" = och, "to" = till); code unchanged

## Added 2026-11-08 (Dexcom Notification Reader, alarm settings)
Notification Reader = Läsare för aviseringar; Notification Access = Åtkomst till aviseringar; Permissions required = Behörigheter krävs; Allow = Bevilja (app)
Mute for 5 minutes / Silence alarm / Silence and close = Tysta i 5 minuter / Tysta larm / Tysta och stäng (app)
Override Do Not Disturb = Ignorera Stör ej-läge; AAPS alarms = AAPS larm (app string alarm_channel_group; standard Swedish would be "AAPS-larm")
trusted BG data source = pålitlig BG-källa; backfill = ifyllning av saknade data (backfill)
xDrip follower mode names stay English

## Added 2026-11-28 (Omnipod 5, AP550)
personal certificate = personligt certifikat; Omnipod 5 controller = Omnipod 5-kontroll; grace period = tidsfrist (as DASH page)
TBR = tillfällig basal (first use "tillfällig basal (TBR)"), plural tillfälliga basaler; zero TBR = tillfällig basal på noll (as DASH page)
Pod Expired = Podden har löpt ut (app); Over %1$s left = Mer än %1$s kvar (app); Pump History = Pumphistorik (app)
infusion set = infusionsset (app); pair wizard = parkopplingsguiden; pump prompt (pump display message) = meddelande
link text "Timezone traveling with pumps" = Resa över tidszoner med pumpar
- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- Omnipod 5: Import certificate = Importera certifikat; Error importing certificate = Fel vid import av certifikat; Unable to connect. = Det går inte att ansluta.
- Omnipod 5 alarms: Blockage detected = Blockering upptäckt; Pod Out of Insulin = Podden har slut på insulin; Pod Shut-Off = Podden har stängts av; Pod Error = Podfel; Check your BG. = Kontrollera ditt BG.
- Omnipod 5: SMB "unable to verify" message follows the DASH app string smb_delivery_status_uncertain
- AP550: Insulin pump not bound = Insulinpumpen är inte parkopplad; Scan = Sök; QR code scan = Skanna QR-kod; Connect Status = Anslutningsstatus
- AP550: Stop / Resume pump Injection = Stoppa / Återuppta insulintillförsel; Turn pump sound on/off = Slå på/av pumpljud; Visualize basal as percentage = Visa basal i procent
- AP550: Hypoglycemia risk alert = Varning för risk för hypoglykemi; 4-hour / Daily total bolus limit = Total bolusgräns för 4 timmar / per dag; AAPS blood glucose data lost = AAPS har förlorat blodsockerdata
- AP550: Communication error, please reconnect the pump = Kommunikationsfel, anslut pumpen igen

To check:
- (no conflicts with the glossary found)

## Added 2026-12-25

- Resistant +x% (chip) = Resistent +%1$d%%
- Sensitive −x% (chip) = Känslig −%1$d%%
- Ends (scene) = Avslutas
- Ongoing (one-off scene, always has an end) = Pågående
- slow absorption = långsam absorption
- Liquor = Sprit
- Load target from = Hämta målvärde från
- Status lights settings = Inställningar för statuslampor
- Compatible phones (wiki page title) = Kompatibla telefoner
- Food is shared through Nightscout (wiki heading) = Mat delas via Nightscout
- Overview watchface = Urtavla med översikt
- Glucose circle (watch) = Glukoscirkel
- Insulin now (watch) = Insulin nu
- %1$s copy %2$d = %1$s kopia %2$d
