# European Portuguese wiki glossary (AndroidAPSdocs, language pt-PT)

Style: simple, clear European Portuguese (Portugal, current spelling of the 1990 agreement:
objetivo, ação, ativo), short sentences, common words. Never Brazilian forms (no "você" pronoun in
running text, no gerund for ongoing actions: "está a carregar", not "está carregando"; ecrã, not tela;
telemóvel or telefone, not celular; ficheiro, not arquivo; definições, not configurações).
Address the reader with the polite 3rd person without pronoun ("Selecione", "o seu telefone"), as
Portuguese software and manuals do. Text quoted from the app keeps the app's own wording.
Numbers: decimal comma (5,5 mmol/l), 2 %, en dash in ranges (1–4 horas), quotes «…».
Units: mg/dl, mmol/l, U for insulin units (as in the app), h / min in text.
Keep "AAPS" (never "AndroidAPS" unless the source says so).
UI labels: use the app's European Portuguese string in bold, exactly as on screen. Current app strings
from Crowdin are in <WORK>/app_all.json ({key,en,tr}); they are newer than the repo; search there first.
If a label looks clearly wrong (Brazilian form, old spelling, wrong meaning), use correct Portuguese
and report it as APP bug.
Names kept in English: Nightscout, Tidepool, xDrip, BYODA, GitHub, GitHub Actions, Android Studio,
AAPS Builder, Autosens, SMB, HbA1c, CGM, fork (IOB, COB, ISF, IC: use the app abbreviations below), workflow names, labels of
English-only tools (GitHub, AAPS Builder page, Android Studio, pump displays): English in bold, a
short Portuguese explanation in brackets is fine.

## Terms (app words win)
loop = loop (app: Loop); closed loop = loop fechado; open loop = loop aberto
Suspend loop = Suspender loop; Resume loop = Retomar loop
Objectives = Objetivos (app has old spelling «Objectivos» - report); Objective N = Objetivo N
BG = glicose (BG); BG Source = Fonte da Glicose (app); target = alvo; temp target = alvo temporário
carbs = hidratos de carbono (app: Hidratos / HC); basal = basal; temp basal = basal temporária (TBR)
Extended bolus = Bólus prolongado (app); bolus = bólus; insulin = insulina; pump = bomba
profile = perfil; Settings = Definições (app); calibration = calibração; reservoir = reservatório
cannula = cânula; Automation = Automatização (app); Maintenance = Manutenção
History browser = Navegador do histórico; Export settings = Exportar definições; master password = Senha Mestre
hypo = hipoglicemia; clinician = médico; caregiver = cuidador / pais
App abbreviations (use them, the app shows them): IOB = IA, COB = HCA, ISF = FSI, IC = IHC, DIA = DAI, TDD = TID, UAM = RNA, LGS = SGB, BGI = IG; Autotune = Autoajuste (app plugin name); hardened mode = modo reforçado
build (verb) = compilar; keystore = keystore; plugin = plugin
SMS commands, JSON keys, anchors, code, image names: unchanged.

## Links to other wiki pages
Link text that names another page must use that page's Portuguese title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## App labels fixed on Crowdin (local values-pt-rPT files are older; these win)
(see app_all.json)

## Decisions from the app review (2026-10-31)
AAPS is masculine in the wiki («o AAPS»); the app still has about 75 «a AAPS» strings (open)
TBR = basal temporária; Status = Estado; watchface (f.): personalizada / predefinida; disconnect = desligar, reconnect = religar
master password = senha mestre; Prime = purgar / purga, Fill (menu, button) = Preencher, physically fill = encher; cannula = cânula
site change = Mudança de local da bomba; Reset (state) = Repor, device reset = Reinício; QuickWizard = Assistente Rápido; master phone = telefone principal

## User decisions
- Wiki: upload and approve. App: translate missing strings + fix clear errors.

## Round 2 (2026-11-21): app completion + wiki
Configuration (menu, was Config Builder) = Configuração; Open plugin = Abrir plugin; Manage = Gerir
Insulin settings = Definições de insulina; Load peak from = Carregar pico de; Patient age = Idade do paciente
fingerstick = glicose capilar; synced from the master = sincronizado a partir do principal
DIA = DAI (Duração da ação da insulina); broadcast = difundir / difusão; Recent searches = Pesquisas recentes
pump screen (AAPS pump tab) = ecrã da bomba; pump log = registo da bomba; cloud sync = sincronização com a nuvem
Insulin change (concentration) = mudança de insulina; write the profile to the pump = escrever o perfil na bomba
Engineering Mode = modo engenheiro (app engineering_mode_enabled «Modo engenheiro»; bold label «Modo engenheiro»), not «modo de engenharia»
Setup (Open Humans button) = Configurar (app setup, fixed on Crowdin 2026-11-21); the page heading «Setup» stays «Instalação» (not the button)
SettingUpAaps/ChangeAapsConfiguration.md = Alterar a configuração do AAPS (H1 and toctree; replaces «Fazer alterações à configuração do AAPS» from round 1)
Release notes (page title, link text to the page) = Notas das Versões; release notes of one version (GitHub link) = Notas da versão
secret (GitHub Actions secret) = secret (m.); pairing secret (Master/Client control) = segredo (de emparelhamento)
download = descarregar in new text; the wiki also uses «transferir» (also normal pt-PT, Android pt-PT says «Transferir»); not unified, see open items
password = senha (app); «palavra-passe» no longer used
backup = cópia de segurança; Notification Reader = Leitor de notificações (app)
fingerstick = glicose capilar (Libre2 «picada no dedo» left: «verifique com uma picada no dedo» is a plain action)
Low Glucose Suspend (running mode) = Suspensão por glicose baixa (wiki, app loop_status_lgs); app key lowglucosesuspend «Suspensão Glicose Baixa» is the odd one (APP bug)
Number of units (Omnipod alert setting) = N.º de unidades (app)
Show battery level reported by OrangeLink/EmaLink/DiaLink = Mostrar o nível de bateria reportado pelo OrangeLink/EmaLink/DiaLink (app)
Combo v2 labels: Successfully paired with Combo = Emparelhamento com a Combo concluído com sucesso; Updating pump status = A atualizar o estado da bomba; Enable verbose Combo logging = Ativar registo detalhado da Combo; Autodetect and automatically enter insulin reservoir change = Detetar automaticamente e registar a troca do reservatório de insulina (app)
Record pump site change = Registar mudança de local da bomba; Record insulin cartridge change = Registar mudança de cartucho de insulina (app)

## Added 2026-11-28 (Omnipod 5, AP550, small pages)
Pair = Emparelhar (app pump_pair); Unpair = Desemparelhar (app pump_unpair); Pump history = Histórico da Bomba (app pump_history)
pair wizard = assistente de emparelhamento; pairing code = código de emparelhamento; connection card = cartão de ligação; overview screen (driver) = ecrã de resumo
pump prompt (pump screen) = aviso (da bomba); infusion set = conjunto de infusão; tubing = tubo; delivery = administração; AAA batteries = pilhas AAA
personal certificate = certificado pessoal; two-factor authentication = autenticação de dois fatores; grace period = período de tolerância (as DASH page)
Pod Error = Erro do Pod (app omnipod_common_pdm_notification_header_pod_error); Pod Expired = Pod expirado (app); Pod status Running = A correr (app omnipod_common_pod_status_running)
Over 50.00 U left = Mais de 50,00 U restantes (app overview_reservoir_concentration_value_over); Unable to verify whether the SMB bolus succeeded = style of app smb_delivery_status_uncertain («… teve sucesso. Atualize o estado do Pod…»)

Driver labels with no app string yet (2026-11-28) - align when the driver strings reach Crowdin:
- AP550: Insulin pump not bound = Bomba de insulina não associada; Scan = Procurar; QR code scan = Ler código QR; Bluetooth is connecting... = O Bluetooth está a ligar...; Pump pair successes = Emparelhamento da bomba concluído
- AP550: Stop / Resume pump Injection = Parar / Retomar injeção da bomba; Connect Status = Estado da ligação; Turn pump sound on/off = Ligar/desligar o som da bomba; Visualize basal as percentage = Mostrar a basal em percentagem
- AP550: Hypoglycemia risk alert = Alerta de risco de hipoglicemia; 4-hour / Daily total bolus limit = Limite total de bólus em 4 horas / Limite total diário de bólus; AAPS blood glucose data lost = Dados de glicose do AAPS perdidos
- Omnipod 5: Import certificate = Importar certificado; Unable to connect. = Não foi possível ligar.; Omnipod 5 certificate imported = Certificado Omnipod 5 importado; Error importing certificate = Erro ao importar o certificado
- Omnipod 5: Pump integration for Omnipod 5. = Integração para a Omnipod 5.; Blockage detected = Bloqueio detetado; Pod Out of Insulin = Pod sem insulina; Pod Shut-Off = Pod desligado; Check your BG. = Verifique a sua glicose.

To check:
- AP550 "Insulin pump not bound" = «não associada», but the app says Pair = Emparelhar; «não emparelhada» may fit better. Keep the app word emparelhar elsewhere.
- AP550 "pump Injection" = «injeção», but the same page uses delivery = administração; decide the driver label when its strings reach Crowdin.

- Omnipod 5 and AP550 driver texts have no app strings yet: the wiki translates them; pump display labels and alarm codes (AP550 H1-L4) stay English with a short explanation; GitHub/OSAID web pages stay English.
- AAPS Builder setup page (SettingUpAaps/BrowserBuildAapsBuilderSetup.md): its buttons are still English in all approved strings, so new strings kept them English for now (2026-11-28). To do later: translate the buttons in one pass over the whole page (about 10 approved strings, some raw HTML) and the texts that quote them.
- Omnipod 5 controller (Insulet handheld device) = PDM Omnipod 5, to keep it apart from controlador = AAPS driver (2026-11-28, best effort).

## Added 2026-12-25

- Resistant +x% (chip) = Resistente +%1$d%%
- Sensitive −x% (chip) = Sensível −%1$d%%
- Ends (scene) = Termina
- Ongoing (one-off scene, always has an end) = Em curso
- slow absorption = absorção lenta
- Liquor = Bebida destilada
- Load target from = Carregar alvo de
- Status lights settings = Definições das luzes de estado
- Compatible phones (wiki page title) = Telefones compatíveis
- Food is shared through Nightscout (wiki heading) = Os alimentos são partilhados através do Nightscout
- Overview watchface = Watchface de visão geral
- Glucose circle (watch) = Círculo da glicose
- Insulin now (watch) = Insulina agora
- %1$s copy %2$d = Cópia %2$d de %1$s
