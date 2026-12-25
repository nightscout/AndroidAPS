# Simplified Chinese app and wiki glossary (AndroidAPS + AndroidAPSdocs, language zh-CN)

Built 2026-11-28 from the approved zh-CN app strings on Crowdin (<WORK>/app_all.json, 5188 strings,
100% translated and approved) and the approved wiki pages (Introduction, AapsScreens, page titles in
<WORK>/titles.txt). Where the app has a word, the app word is the standard. Where the app uses two
words for one thing, the choice is in "App inconsistencies". Not yet reviewed by a native speaker.

## Style
- Simple, clear standard Mandarin (Mainland usage, Simplified characters). Short sentences, common
  words, as in a medical device manual. No internet slang, no 4-character idioms where a plain word
  works (not "放之四海而皆准", but "通用的").
- Address the reader with 您 (app: 184 strings with 您, 48 with 你). The approved wiki mixes 您/你;
  new text uses 您 (chosen 2026-11-28, best effort). Imperatives: "请点击……", "请选择……"; a short
  step can drop 请 ("点击 **确定**。").
- Buttons and short labels: short verb or noun forms as the app has them (保存, 取消, 确定, 启用, 删除).
- Punctuation in Chinese text: full-width ，。：；？！（）、 and Chinese quotes “…”. The app has both
  （ and ( in about equal numbers; new wiki text uses full-width （）： when the bracket or colon
  belongs to Chinese text.
- Half-width (ASCII) characters stay half-width in: code, placeholders (`%1$s`, `%.2f`), URLs, file
  names, SMS commands (`BOLUS 1.2`), JSON keys, anchors `(name)=`, numbers, units, version numbers,
  and brackets that only hold Latin text or numbers, e.g. "(0 - 12)". `%1$s:` in an app format string
  keeps the English colon type when the English string is only a placeholder pattern.
- Spaces: one half-width space between Chinese characters and Latin letters or digits
  ("AAPS 的", "每 5 分钟", "启用 SMB"). This is the majority in the app (1793 vs 802) and in the
  Introduction page. No space next to full-width punctuation ("（IOB）", "SMB，"). The approved
  AapsScreens page writes no spaces ("IOB可能为负数"); do not rewrite approved strings only for spacing
  (chosen 2026-11-28, best effort).
- Numbers: decimal point (5.5), no thousands separator in values. Percent without space (20%).
  Ranges with a half-width hyphen as the app does ("0 - 12") or 至 in prose ("1 至 4 小时").
- Units, always half-width and with a space after the number: insulin U ("5 U"), rate U/h
  ("0.5 U/h"), mmol/L and mg/dL (exactly this case; app `mmol`, `mgdl`), grams g ("20 g"; app
  format_carbs uses 克, units_format_grams uses g; wiki: g). Time in Chinese: 秒, 分钟, 小时, 天
  ("30 分钟", "2 小时"). Short app labels may show min / h; quote them as on screen.
- Keep "AAPS" (never "AndroidAPS" unless the source says so). Do not translate "AAPS" to "安卓 APS".
- Stays English (Latin letters): AAPS, AAPSClient, OpenAPS, oref0/oref1, AMA, SMB, UAM, IOB, COB, ISF,
  IC, DIA, TDD, TBR, LGS, BGI, Autosens, Autotune, DynISF, Superbolus (with Chinese, see terms),
  Nightscout, NSClient, Tidepool, xDrip+, BYODA, Juggluco, CGM, Pod, RileyLink, OrangeLink, Wear OS,
  Android Auto, GitHub, Android Studio, AAPS Builder, PIN, SMS (also 短信), OTP, API, Bluetooth may be
  蓝牙. Product names of pumps and sensors (Dexcom, Libre, Omnipod DASH, Medtrum, Equil, CareLevo) stay
  as the brand writes them; a Chinese brand name may follow in brackets once (德康 Dexcom, 雅培 Libre).
- Abbreviations: first use on a page "中文（ABBR）", e.g. 活性胰岛素（IOB）; then the abbreviation alone.
- UI labels in the wiki: the app's Chinese string in bold, exactly as on screen (**大剂量向导**). Take
  it from <WORK>/app_all.json; local values-zh-rCN files are older. If an app label is clearly wrong,
  use correct Chinese in the text and report it as an APP bug.
- Labels of English-only tools (GitHub, AAPS Builder, Android Studio, pump displays, xDrip+): English
  in bold, short Chinese explanation in brackets is fine: **Fork**（复刻）.
- Phone menus (Android): use the Chinese Android names; they differ by phone maker, so say "例如".
- SMS commands, JSON keys, anchors, code, image names: unchanged.

## Terms (English = zh-CN). App label wins for UI words.

### Loop and modes
- loop / looping = 闭环 (app Loop, configbuilder_loop); Loop (plugin) = 闭环
- closed loop = 闭环 (app closedloop); open loop = 开环 (app openloop)
- full closed loop = 全闭环 (wiki title); hybrid closed loop = 混合闭环 (wiki)
- looper = 闭环用户 (chosen 2026-11-28, best effort)
- Low Glucose Suspend (LGS) = 低血糖暂停（LGS） (app loop_status_lgs; see inconsistencies)
- running mode = 运行模式 (app running_mode)
- suspend loop = 暂停闭环 (app); loop suspended = 闭环已暂停 (app has "闭环暂停了")
- resume loop = 恢复闭环 (app running_mode_resume); resume = 恢复
- disable loop = 禁用闭环; loop disabled = 闭环禁用 (app)
- disconnect pump = 断开泵连接 (app disconnectpump); reconnect pump = 重新连接泵 (app)
- pump disconnected = 泵已断开 (app)
- APS / artificial pancreas system = 人工胰腺系统（APS） (wiki)
- algorithm = 算法; reference design = 参考设计 (wiki)

### Glucose and targets
- BG / blood glucose = 血糖 (app bg_label); glucose = 血糖 (app history_group_glucose)
- BG source = 血糖来源 (app configbuilder_bgsource); BG value = 血糖值
- BG check = 指血检查 (app careportal_bgcheck); fingerstick = 指血 (app)
- target = 目标 (app loop_status_target; target_label = 血糖控制目标值)
- low target / high target = 目标下限 / 目标上限 (chosen 2026-11-28, best effort; app TT dialog: 临时目标值下限值 / 上限值)
- target range = 目标范围; in range = 在范围内 (app); time in range (TIR) = 在目标范围的时间（TIR） (app tir)
- LOW mark / HIGH mark = 低值标记 / 高值标记 (app)
- temp target / TT = 临时目标 (app; also short label tt_label)
- Eating Soon (TT) = 马上吃饭 (app temp_target_eating_soon; see inconsistencies)
- Activity (TT) = 活动 (app); Hypo (TT) = 低血糖 (app temp_target_hypo); Manual = 手动 (app)
- hypo / hypoglycemia = 低血糖; hyper / hyperglycemia = 高血糖 (app cgp_hyper)
- delta = 增量 (app delta); avg delta = 平均增量 (chosen 2026-11-28, best effort)
- prediction / predictions = 预测 (app); prediction line = 预测线 (wiki)
- eventual BG = 最终血糖 (chosen 2026-11-28, best effort)
- deviation = 偏差 (app graph_series_deviations); deviation slope = 偏差斜率 (app)
- BGI (blood glucose impact) = 血糖影响（BGI） (app pref_show_bgi)
- stale data = 失效数据 (app)
- smoothing = 平滑 (app); calibration = 校准 (app)

### Insulin and dosing
- insulin = 胰岛素; bolus = 大剂量 (app; never 追加量); basal = 基础率 (app basal_label)
- basal insulin (the kind of insulin, in prose) = 基础胰岛素; basal rate = 基础率 (app)
- temp basal / TBR / temporary basal rate = 临时基础率（TBR） (app, 99 strings)
- cancel temp basal = 取消临时基础率; zero temp = 零临时基础率 (wiki)
- extended bolus = 扩展大剂量 (app uel_extended_bolus; some labels add "(方波)")
- meal bolus = 餐时大剂量 (app); correction bolus = 矫正大剂量 (app careportal_correctionbolus)
- snack bolus = 零食大剂量 (app); pre-bolus = 提前大剂量 (chosen 2026-11-28, best effort)
- SMB / Super Micro Bolus = SMB（微型大剂量） (app pref_show_bolus, objectives)
- UAM / unannounced meals = UAM（未报备进餐） (app pref_summary_aps_use_uam)
- Superbolus = 超级大剂量（Superbolus） (app superbolus)
- IOB / insulin on board = 活性胰岛素（IOB） (app iob_label)
- basal IOB = 基础 IOB (app)
- COB / carbs on board = 活性碳水化合物（COB） (app cob_label)
- ISF / insulin sensitivity factor = 胰岛素敏感系数（ISF） (app isf_label_exam)
- IC / I:C / carb ratio = 碳水系数（IC） (app ic_label; see inconsistencies)
- DIA / duration of insulin action = 胰岛素作用持续时间（DIA） (app dia_label_exam)
- peak (insulin curve) = 峰值 (app peak_label); insulin peak time = 胰岛素峰值时间 (app)
- TDD / total daily dose = 每日总剂量（TDD） (app fallback_smb_no_tdd; status label is "TDD", tdd_total "TDD 总量")
- max IOB = 最大 IOB (app); max basal = 最大基础率 (app); max bolus = 最大大剂量 (app)
- maximum carbs = 最大允许碳水 (app)
- delivery (insulin) = 输注 (app, 230 strings; not 输送, not 注射)
- deliver / give a bolus = 输注大剂量
- insulin units (prose) = 单位; U (unit symbol) = U
- insulin concentration = 胰岛素浓度 (app); Insulin concentration support = 胰岛素浓度支持 (app)
- Fiasp / Lyumjev = Fiasp / Lyumjev (brand names; app adds Chinese in brackets)

### Carbs and food
- carbs = 碳水化合物 (app menu_carb, carbs); short form 碳水 only where the app label has it
  (碳水时间, label_carbs_g "碳水 (g)")
- eCarbs / extended carbs = 扩展碳水（eCarbs） (app uel_extended_carbs; see inconsistencies)
- carb time = 碳水时间 (app wizard_carb_time)
- carb absorption = 碳水吸收 (wiki); slow carb absorption = 碳水化合物缓慢吸收 (wiki)
- meal = 进餐 / 餐; Meals (client role) = 餐食 (app)
- food = 食物 (app food_management); food database = 食物数据库 (app)
- fat / protein / energy = 脂肪 / 蛋白质 / 能量 (app)

### Profile and sensitivity
- profile = 配置文件 (app, 188 strings; never 档案, never 个人资料)
- local profile = 本地配置文件 (app)
- profile switch = 配置文件切换 (app careportal_profileswitch); to switch profile = 切换配置文件
- profile percentage = 配置文件百分比 (app profilepercentage "配置文件的百分比")
- time shift = 时间偏移 (app timeshift_label)
- activate profile = 激活配置文件 (app); clone = 克隆 (app)
- Profile helper = 配置文件助手 (app)
- sensitivity (Autosens, plugin, detection) = 灵敏度 (app loop_status_sensitivity)
- Sensitivity detection = 灵敏度检测 (app configbuilder_sensitivity, wiki title)
- insulin sensitivity (body, in prose) = 胰岛素敏感性 (app pref_summary_aps_high_tt_raises_sensitivity)
- insulin resistance = 胰岛素抵抗 (app)
- Autosens = Autosens (keep Latin; app also has 自动灵敏度 in some labels)
- Autotune = Autotune (keep Latin; see inconsistencies)
- Dynamic ISF / DynISF = 动态 ISF (app openaps_smb_dynamic_isf "动态ISF(胰岛素敏感系数)")

### Devices
- pump = 泵; insulin pump = 胰岛素泵 (app configbuilder_pump); pump driver = 泵驱动程序 (app)
- virtual pump = 虚拟泵 (app)
- pod = Pod (app, Latin, "激活Pod", "停用Pod", "丢弃Pod")
- patch = 贴片 (app, 162 strings); patch pump = 贴片泵 (app patch_connect_new)
- activate = 激活 (app); deactivate = 停用 (app); discard (pod/patch) = 丢弃 (app discard)
- reservoir = 储药器 (app reservoir_label); insulin cartridge change = 更换储药器 (app)
- cannula = 输注导管 (app cannula); cannula age = 管路使用时间 (app triggerCannulaAgeLabel)
- infusion set = 输注管路 (chosen 2026-11-28, best effort; app has 输液器, 管路, 输注装置, 输注管路)
- infusion site = 输注部位 (app manage_site_rotation_desc)
- prime = 充盈 (app step_prime); Prime/Fill = 充盈/填充 (app prime_fill)
- pump site change = 泵位置变更 (app careportal_pump_site_change; prose: 更换输注部位)
- site rotation = 部位轮换 (app pref_title_site_rotation_* and the Manage sheet label site_rotation; changed 2026-11-28, was 部位轮替)
- battery = 电池; battery change = 更换电池 (app diaconn "电池更换"); low battery = 电量低
- sensor = 传感器 (app; not 探头, not 动态); sensor age = 传感器使用时间 (app)
- sensor insert = 传感器植入 (app cgm_sensor_insert); sensor start / stop = 传感器启动 / 传感器停止 (app)
- sensor change = 更换传感器 (chosen 2026-11-28, best effort); warm-up = 预热 (app)
- CGM = CGM; first use in prose: 连续血糖监测（CGM） (chosen 2026-11-28, best effort)
- transmitter = 发射器 (wiki)
- insulin age = 胰岛素使用时间 (app)
- pair / pairing = 配对 (app); unpair = 取消配对 (app); Bluetooth bonding = 蓝牙配对 (app; prose: 蓝牙绑定（bonding）)
- device = 设备; phone = 手机; smartphone = 智能手机
- watch = 手表; smartwatch = 智能手表; watchface = 表盘 (app)
- complication (Wear OS) = 小工具 (app pref_complication_1..5; see inconsistencies)
- tile (Wear OS) = 卡片 (app tile_settings; see inconsistencies)
- widget (home screen) = 小部件 (app widget_description)

### Screens, menus, buttons
- Overview / main screen = 主界面 (chosen 2026-11-28, best effort; the app has no Overview label)
- Home (icon, a place: "at home") = 家 (app home_icon_label; correct, it is a location, not a home page)
- Manage (sheet) = 管理 (app manage)
- Configuration = 配置 (app nav_configuration); Config Builder (old name) = 配置构建器 (chosen 2026-11-28, best effort)
- Preferences = 首选项 (app search_category_preferences "首选项设置"); Settings = 设置 (app)
- plugin = 插件 (app); Plugin preferences = 插件选项 (app)
- Treatments = 治疗 (app treatments); treatment = 治疗; Treatments history = 治疗历史 (app)
- Careportal / Care Portal = 护理记录 (app careportal; see inconsistencies)
- Actions (tab / tile) = 手动操作 (app label_actions_tile); action (general) = 操作
- Bolus wizard = 大剂量向导 (app boluswizard); Calculator (menu) = 计算器 (app menu_wizard)
- QuickWizard = 快速向导 (app)
- QuickLaunch = 快速启动器 (app quick_launch_configure)
- Setup Wizard = 设置向导 (app nav_setupwizard)
- Objectives = 目标 (app objectives); Objective N = 目标 N (app objectivenotstarted)
- exam (objectives) = 测验 (app objectives_open_exam)
- History browser = 历史浏览 (app nav_history_browser)
- Statistics = 统计 (app statistics)
- Maintenance = 维护 (app); Log files = 日志文件 (app); Log settings = 日志设置 (app)
- Export settings / Import settings = 导出设置 / 导入设置 (app exportsettings, uel_import_settings)
- backup = 备份 (wiki title)
- Reset Databases = 重置数据库 (app)
- About / Exit = 关于 / 退出 (app)
- master password = 主密码 (app); password = 密码; PIN = PIN 码 (app)
- OK = 确定; Cancel = 取消; Save = 保存; Delete = 删除; Add = 添加; Edit = 编辑; Close = 关闭 (all app)
- Confirm = 确认; Retry = 重试; Refresh = 刷新; Yes / No = 是 / 否; Next = 下一步; Back = 返回;
  Finish = 完成; Skip = 跳过; Start = 开始; Stop = 停止 (all app)
- Enabled / Disabled = 已启用 / 已禁用 (app automation_enabled, widget_rm_disabled)
- On / Off = 开 / 关 (app on/off); Option On / Off = 开启 / 关闭 (app)
- Status = 状态; Loop status = 闭环状态 (app)
- Unknown = 未知 (app)
- simple mode = 简单模式 (app); hardened mode = 强化模式 (app); engineering mode = 工程模式 (app)

### Careportal events (app labels)
- Note = 备注; Announcement = 通告; Question = 问题; Exercise = 运动
- Sickness = 生病; Stress = 压力; Alcohol = 饮酒; Feeling low / high = 体感低血糖 / 体感高血糖
- Temp Basal Start / End = 临时基础率开始 / 临时基础率结束
- Settings Export = 设置导出

### Automation and scenes
- Automation = 自动化 (app, plugin name on screen since 2026-11-28)
- automation rule = 自动化规则 (wiki)
- trigger = 触发器 (app automation_choose_trigger); condition = 条件 (app)
- action (automation) = 动作 (app automation_choose_action "添加动作")
- Run automations = 运行自动化 (app)
- scene = 情景 (app, also "情景模式" in some strings); follow-up scene = 后续情景 (app)
- run scene / activate scene = 运行情景 / 激活情景 (app)
- preset = 预设 (app); TT preset = 临时目标预设 (app)

### Remote, sync and alerts
- master (phone that runs the loop) = 主机 (app setupwizard_pairing_status_client_paired "已与主机配对")
- main phone = 主手机 (app pref_syncs_with_main_phone)
- client = 客户端 (app); Authorized clients = 已授权的客户端 (app)
- Pair with master = 与主机配对 (app); Allow client control = 允许客户端控制 (app)
- client roles: Read-only = 只读; Meals = 餐食; Caregiver = 照护者; Admin = 管理员; Role = 角色 (all app)
- follower = 关注者 (wiki); following (only) = 跟踪 (wiki title FollowingOnly)
- caregiver = 照护者 (app)
- remote control = 远程控制 (app); remote monitoring = 远程监控 (app nsclient_label, wiki title)
- sync / synchronization = 同步; Full synchronization = 完全同步 (app full_sync)
- upload = 上传; uploader = 上传器 (app)
- reporting server = 报告服务器 (wiki title)
- access token = 访问令牌 (app); API secret = API 密钥 (app)
- websockets = websockets (app keeps Latin)
- SMS Communicator = SMS 短信通讯器 (app smscommunicator); SMS commands = 短信指令 (wiki title)
- Authenticator (app) = 身份验证器 (app smscommunicator_otp_reset_btn); Authenticator setup = 身份验证器设置 (app smscommunicator_tab_otp_label, fixed 2026-11-28)
- alarm = 警报 (app alarm_icon_label, omnipod alerts); alert = 警报; warning = 警告 (app)
- notification = 通知 (app); Notification Reader = 通知读取器 (app)
- reminder = 提醒 (app)
- snooze = 延后 (app snooze_alert "AAPS 警报延后", snooze, snooze_15m "延后 15 分钟"); silence = 静音 (app);
  mute = 静音 (app). "Bolus snooze" (algorithm) is a different thing: 大剂量延迟 / 大剂量暂缓 (app).
- bolus advisor = 大剂量顾问 (app bolus_advisor, uel_bolus_advisor); not 大剂量向导 (that is the Bolus wizard)
- urgent = 紧急 (app)

### Build and technical (wiki)
- build (verb) = 构建; build (noun) = 构建版本; Building AAPS = 构建 AAPS (wiki title has "构建（Building）AAPS")
- browser build = 浏览器构建 (wiki title "AAPS 浏览器构建指南")
- repository = 仓库; fork = 复刻（fork）; branch = 分支; master branch = master 分支 (wiki)
- development branch = 开发分支 (wiki title)
- keystore = 密钥库（keystore）; signing key = 签名密钥 (chosen 2026-11-28, best effort)
- workflow = 工作流（workflow）; secret (GitHub) = secret（密钥）
- release notes = 发布说明 (wiki title); version = 版本
- troubleshooting = 故障排除 (wiki titles)
- open source = 开源; documentation = 文档 (wiki)
- developer options (Android) = 开发者选项

## Links to other wiki pages
Link text that names another page must use that page's Chinese title from <WORK>/titles.txt or
<WORK>/titles_proposed.txt. If the page has no title yet, translate it and add
`Folder/Page.md = title` to your <name>.terms.txt.

## App inconsistencies (2026-11-28; the first word is the one to use)
Where the app uses two words for one thing, use the first; fix the other in the app when touched.
- 您 (184) over 你 (48) for "you".
- Automation: 自动化 (aaps_automation_icon_label, quick_launch_category_automation, system_automation)
  over 自动操作 (automation x2, objectives_auto_objective, uel_automation_removed) (fixed 2026-11-28:
  the plugin is 自动化 on screen now; quote **自动化**, the old "quote 自动操作" rule is out of date).
- Careportal: 护理记录 (careportal) over 护理功能 (uel_careportal) and 关怀入口
  (quick_launch_category_care) (fixed 2026-11-28).
- profile switch: 配置文件切换 (careportal_profileswitch, uel_profile_switch, profileswitch_label)
  over 切换配置文件 (status_profile_switch, a short wear label, left) and 配置切换
  (pref_summary_ns_receive_profile_switch and 5 more) (配置切换 fixed 2026-11-28).
- profile: 配置文件 over 配置 (pref_title_autotune_auto_switch_profile, autotune_check_input_profile_button,
  quick_launch_no_profiles "本地配置") and 个人资料 (nav_profile_helper_desc) (fixed 2026-11-28).
- sensitivity: 灵敏度 (loop status, detection, sensitivity) over 敏感度 (sensitivity_label
  "敏感度插件") and 敏感性 (only for physiological insulin sensitivity) (sensitivity_label fixed 2026-11-28).
- Autosens: keep "Autosens"; app also 自动灵敏度, 自动敏感度, 自动敏感系数优化 and the wrong 自动传感器
  (autosenscompared, autosenslabel - "auto sensor", see bugs) (fixed 2026-11-28).
- Autotune: keep "Autotune"; app also 自动调整, 自动协调, 自动调谐, 自动调试 (autotune, autotune_run,
  autotune_run_cancelled, autotune_warning_during_run ...) (fixed 2026-11-28).
- IC: 碳水系数（IC） (ic_label) over 碳水化合物系数（ICR） (ic_long_label) and
  胰岛素与碳水化合物的比率 (ic_label_exam, exam text only) (ic_long_label fixed 2026-11-28).
- TDD: 每日总剂量 (fallback_smb_no_tdd, do_you_want_recalculate_tdd_stats) over 日总量 (status_tdd)
  and 胰岛素输注日总量 (tdd_total) (fixed 2026-11-28: status_tdd is now "TDD", tdd_total "TDD 总量").
- LGS: 低血糖暂停 (loop_status_lgs, alarm_low_bg_suspended) over 低血糖维持模式 (lowglucosesuspend,
  objectives_maxiobzero_objective, version_expire) and 低血糖模式 (uel_lgs_loop_mode) (fixed 2026-11-28).
- extended bolus: 扩展大剂量 over 方波大剂量 (manage_extended_bolus_desc, objectives_exam_learned_ecarbs)
  (fixed 2026-11-28).
- eCarbs: 扩展碳水 (uel_extended_carbs) over 碳水化合物 (menu_ecarb, action_ecarbs - same word as plain
  carbs, a user cannot tell the two buttons apart) and 碳水时间偏移功能 (extendedcarbs_handling)
  (fixed 2026-11-28).
- carbs: 碳水化合物 in labels and prose; 碳水 is fine in short labels the app already has.
- Eating Soon TT: 马上吃饭 (temp_target_eating_soon, the preset button) over 很快吃饭 (eatingsoon)
  (fixed 2026-11-28; start_eating_soon_tt is now 开始“马上吃饭”临时目标).
- Hypo TT: 低血糖 (temp_target_hypo, hypott_label) over 低 (hypo) and 低的临时目标 (start_hypo_tt)
  (fixed 2026-11-28).
- Prime/Fill: 充盈/填充 (prime_fill, equil_fill) over 充盈/输注 (menu_prime_fill; 输注 means delivery)
  (fixed 2026-11-28).
- site rotation: 部位轮换 (pref_title_site_rotation_*) over 部位轮替 (site_rotation) (fixed 2026-11-28).
- pump site change: 泵位置变更 (careportal label) vs 泵注射部位更换 (message) vs 记录泵管路更换
  (record_pump_site_change). In prose say 更换输注部位.
- cannula: 输注导管 (cannula) over 导管, 管路 and 留置针 (pref_title_cage_warning/critical)
  (留置针 fixed 2026-11-28).
- infusion set: 输注管路 over 输液器, 管路, 输注装置.
- reservoir: 储药器 (most) over 储液器 (combov2_error_10, combov2_insufficient_insulin_in_reservoir)
  (fixed 2026-11-28).
- delivery: 输注 (230) over 输送 (20) and 注射 (35).
- bolus: 大剂量 over 推注 (15 strings in Medtrum, EOPatch, Omnipod DASH, bolus_constraint_applied_warn,
  treatment_*_desc, bolus_advisor_message ...) (fixed 2026-11-28).
- Export settings: 导出设置 (exportsettings) over 导出配置 (nav_export, export_to); Import: 导入设置
  over 导入配置 (import_setting) (fixed 2026-11-28).
- Preferences: 首选项 over 参数选项 (autosens_disabled_in_preferences, uam_disabled_in_preferences)
  and 偏好 (fixed 2026-11-28, 13 strings).
- alarm: 警报 (alarm_icon_label) over 报警 (alarm) (fixed 2026-11-28, 20 strings: alarm, urgent_alarm,
  clear_alarms, alarm_short, ns_alarm_options, stale data thresholds, pump alarm lists ...). Omnipod
  "Silence Alerts" is now 静默警报 (was 静默报警).
- snooze: 延后 (snooze_alert, sending_snooze) over 稍后再响 (snooze) and 延迟 (snooze_15m ...)
  (fixed 2026-11-28).
- complication: 小工具 (pref_complication_1..5, layout) over 复杂功能 (pref_complication_settings) and
  折叠 (pref_complication_tap_action, pref_unicode_in_complications - wrong) (fixed 2026-11-28).
- tile: 卡片 (tile_settings) over 磁贴 (scene_not_available) (fixed 2026-11-28).
- widget: 小部件 (widget_description) over 小组件 (widget_configuration) (fixed 2026-11-28).
- patch: 贴片 over "Patch" (string_activate_patch "激活Patch") and 储药贴 (step_prepare_patch,
  change_patch_label) (fixed 2026-11-28).
- discard: 丢弃 over 放弃 / 忽略 (patch_forced_discard "忽略" is wrong for a button that discards a patch)
  (fixed 2026-11-28).
- Next: 下一步 (next) over 下一个 (next_button) (fixed 2026-11-28). objectives_exam_next stays 下一个:
  in the exam it means "next question", like its neighbours 下一个未完成的 / 下一个未回答.
- Spacing and brackets: the app mixes "IOB活性胰岛素", "SMB短信" and "动态 ISF"; new text follows the
  style rules above.

## Clear app errors seen (fix on Crowdin; check with app_fix.js --dry first)
All items below were fixed on Crowdin on 2026-11-28 (app_fixes_r1), except where noted.
- rileylink_error_pod_unreachable "Pod unreachable" = 无法连接主机 (主机 = master) -> 无法连接 Pod (fixed 2026-11-28)
- diaconn_pairing "Diaconn Pump Pairing" = 断开泵配对 ("disconnect") -> Diaconn 泵配对 (fixed 2026-11-28)
- waiting_for_disconnection "Waiting for disconnection" = 正在等待连接 -> 正在等待断开连接 (fixed 2026-11-28)
- hypo "Hypo" = 低 -> 低血糖 (fixed 2026-11-28)
- menu_ecarb / action_ecarbs "eCarbs" = 碳水化合物 -> 扩展碳水 (fixed 2026-11-28)
- menu_prime_fill "Prime/Fill" = 充盈/输注 -> 充盈/填充 (fixed 2026-11-28)
- autosenscompared / autosenslabel 自动传感器 ("auto sensor") -> Autosens (fixed 2026-11-28)
- autotune_revert_input_profile_button "Revert input profile" = 检查输入配置 ("check") -> 还原输入配置文件 (fixed 2026-11-28)
- medtronic_cmd_desc_set_basal_profile "Set Basal Profile" = 获得基础率配置文件 ("get") -> 设置基础率配置文件 (fixed 2026-11-28)
- medtronic_cmd_desc_get_basal_profile "Get Basal Profile" = 获得基础率 -> 获取基础率配置文件 (fixed 2026-11-28)
- medtronic_pump_battery_nizn "NiZn (Extended view)" = 锂(扩展视图) ("lithium") -> 镍锌(扩展视图) (fixed 2026-11-28)
- cwf_comment_rig_battery_ext "Global loop battery" = 全球循环电池 -> 闭环设备电池 (fixed 2026-11-28)
- cwf_comment_*_ext: "from AAPSClient or AAPSClient2" mostly translated 和 ("and") -> 或 (fixed 2026-11-28)
- description_wear "Monitor and control AAPS using your WearOS watch." = 使用您的WearOS 监视器监控AAPS
  (control lost, 监视器 = monitor device) -> 使用您的 Wear OS 手表监控和控制 AAPS。 (fixed 2026-11-28)
- pref_unicode_in_complications "Unicode in Complications" = 折叠中的代码 -> 小工具中的 Unicode (fixed 2026-11-28)
- pref_complication_tap_action = 折叠Tap操作 -> 小工具点击操作 (fixed 2026-11-28)
- configbuilder_sync "Communication" = 通迅 (typo) -> 通讯 (fixed 2026-11-28)
- uam_disabled_oref1_not_selected: 敏感都插件 (typo) -> 灵敏度插件 (fixed 2026-11-28)
- quick_launch_no_automation: 自动化动 (typo) -> 自动化动作 (fixed 2026-11-28)
- quick_launch_edit_profile_preset "Edit profile preset" = 编辑配置文件 -> 编辑配置文件预设 (fixed 2026-11-28)
- syncing_records "Syncing records, %1$d left" = 正在同步记录， %1$d left (English left) -> 正在同步记录，剩余 %1$d 条 (fixed 2026-11-28)
- notification_message: placeholder %s where English has %1$s (app_check flag) -> 通知：%1$s (fixed 2026-11-28)
- openapsma_autosens_max_summary: lost "%%" (app_check flag) (key not in the current app strings any more)- app_check.js also flags line-break or tag differences in 12 strings (Omnipod activation wizard,
  scene_wizard_info_bathing, metadata_warning_different_device, common_values, u200_with_profile,
  objectives_smb_learned, objectives_auto_gate, objectives_exam_learned_concentration3); read them
  against the English before the wiki quotes them.

## App fixes 2026-11-28
Two passes (app_fixes_r1: 140 strings, app_fixes_r2: 138 strings) were uploaded and approved. The wiki
must quote what the app says NOW (take labels from a fresh app_check.js run, not old wiki text):
- Objectives: 6 = 从低血糖暂停（LGS）开始闭环, 8 = 必要时调整基础率和比率，然后启用 Autosens,
  10 = 启用自动化.
- Automation plugin = **自动化** on screen (automation, objectives_auto_objective). The old note "quote
  **自动操作**" is out of date.
- Communication (setup wizard / Config Builder) = **通讯** (was the typo 通迅).
- TDD: status label **TDD**, tdd_total **TDD 总量**; recalculate dialog says 每日总剂量（TDD）.
- Careportal = **护理记录** everywhere (also the QuickLaunch category, was 关怀入口).
- QuickLaunch description: 自定义主界面上的快速操作按钮 (was 概览).
- Open Objectives = **打开目标** (was 开放目标); Open mode minimum change = 开环模式最小调整值.
- Bolus advisor = **大剂量顾问** (bolus_advisor, pref_title_use_bolus_advisor 使用大剂量顾问).
- Watchface = 表盘 (授权自定义表盘; xDrip+ IOB summary).
- Export / Import settings = **导出设置** / **导入设置** (also nav_export, import_setting; export_to 导出设置到).
- Preferences = 首选项 in all messages (参数选项 / 偏好 / 偏好设置 are gone).
- alarm = 警报 (alarm, urgent_alarm 紧急警报, clear_alarms 清除警报, pump alarm lists, NS 警报).
  Omnipod **Silence Alerts** = **静默警报**; expiration alert = 已启用过期警报 (reminder stays 已启用过期提醒).
- snooze = **延后** (snooze, 延后 15 分钟 / 30 / 60).
- bolus = 大剂量 in all messages (推注 is gone).
- reservoir = 储药器 (Combo v2 too); patch = 贴片 (EOPatch **激活贴片**, Medtrum **更换贴片** / **激活贴片**,
  CareLevo **贴上贴片**); discard = 丢弃 (EOPatch and Medtrum buttons and texts).
- Omnipod wizard: **填充 Pod**, **贴上 Pod** (was 粘贴Pod), **正在停用 Pod** (title while it runs),
  **Pod 已丢弃**; DASH **连接质量**; RileyLink **RileyLink 统计**.
- Pairing buttons: **配对** (core pairing) and **Insight 配对** (both were "pairing in progress").
- Automation: xor = **异或**, Change smoothing = **更改平滑方法**.
- Scenes: 启用 SMB / 重新启用 SMB, 撤销配置文件更改, 当前的配置文件切换将被替换.
- Insulin: Activate insulin = **激活胰岛素**.
- SMS: Authenticator setup = **身份验证器设置**; Loop resumed = 闭环已恢复.
- Wear: Loop Result = 闭环结果, Calculator Percentage = 计算器百分比, Matching divider = 匹配分隔线,
  Widget configuration = 小部件配置.
- Client pairing: 扫描主机的二维码, 二维码：仅 Nightscout, 重试 (was 请重试).
- Next (setup wizard button next_button) = **下一步**.

Third pass (app_fixes_r3, 34 strings, uploaded and approved):
- Open Humans stays the product name **Open Humans** everywhere (开源人类项目 is gone): plugin name,
  description, notifications, **登录到 Open Humans**, **最后一步** (Final touches), **仅在充电时**
  (Charging only). Lists: **上传的数据** / **不上传的数据**, 自由文本字段, 配置文件切换. Logout button =
  **登出** (setup_completed_info now says 登出, was 注销).
- Dana plugin names are product names: **Dana-i/RS**, **DanaR**, **DanaR 韩版**, **DanaRv2**,
  **Dana 泵设置** (丹纳 is gone; descriptions say DANA Diabecare R / RS).
- Autotune: **选择要调整的配置文件** (Select profile to tune); 自动调参 is gone.
- DynamicISF adjustment factor = **动态 ISF 调整系数** (and 动态 ISF 调整系数 %).
- Food: **编辑食物** (like 添加食物), **碳水 (g)**.
- Quick wizard: **使用血糖**, **碳水时间** (same as wizard_carb_time).
- Automation action: **将平滑方法更改为 %1$s** (matches 更改平滑方法).
- eCarbs in the wizard line = **扩展碳水** (like menu_ecarb).
Fourth pass (app_fixes_r4, 5 strings, uploaded and approved):
- critical threshold = **临界阈值** (7 of 8 status-light strings had it). Cannula now matches the
  others: **输注导管使用时长临界阈值** and **输注导管使用时长阈值提醒** (was 使用时间严重阈值 /
  使用时间警告阈值). The plain label "Critical" (critical) stays 严重.
- Omnipod: **静默警报失败** (Failed to silence alerts, was 静音警报失败), **当前 Pod 警报** (Active Pod
  Alerts, was Pod活动提醒), **禁用暂停警报** (Disable Suspend Alerts, was 禁用暂停提醒).
- Wiki strings that quote the old Omnipod labels: WORK/app_fixes_r4.wiki_todo.txt (12 strings).
- Full list of today's changed app strings (all rounds): WORK/app_labels_changed_2026-11-28.txt
  (local work file, not in this repo).

## Decisions (2026-11-28)
- you = 您 (chosen 2026-11-28, best effort; app majority).
- Space between Chinese and Latin/digits; full-width punctuation in Chinese text (chosen 2026-11-28,
  best effort; app majority and Introduction page).
- bolus = 大剂量, basal = 基础率, temp basal = 临时基础率 (app, very consistent).
- profile = 配置文件 (app, 188 strings).
- sensor = 传感器 (app); the wiki's 探头 and 动态 are not used in new text.
- loop = 闭环 also for the plugin name; open loop = 开环.
- master = 主机, client = 客户端 (app). Do not use 主机 for anything else (see the Pod bug above).
- Automation = 自动化 (chosen 2026-11-28; the app now says 自动化 on screen).
- Objectives = 目标 (app). It is the same word as target 目标; in prose where it could be read as a
  glucose target, write "目标（Objectives）" on first use, or "学习目标" (chosen 2026-11-28, best effort).
- Overview = 主界面 (chosen 2026-11-28, best effort).
- Abbreviations IOB, COB, SMB, ISF, IC, DIA, TDD, TBR, LGS, UAM stay Latin, with the Chinese term in
  full-width brackets on first use.

## Objectives (from app objectives.xml, for reference)
1 Setting up visualization and monitoring, and analyzing basals and ratios = 设置可视化的连续血糖监测系统，并且分析胰岛素基础率和比率。 (app; long)
2 Learn how to control AAPS = 学习如何控制 AAPS
3 Prove your knowledge = 证明你的知识 (app uses 你 here)
4 Starting on an open loop = 开始开环
5 Understanding your open loop, including its temp basal recommendations = 了解你的开环，包括它的临时基础率建议
6 Starting to close the loop with Low Glucose Suspend = 从低血糖暂停（LGS）开始闭环 (app since 2026-11-28)
7 Tuning the closed loop, raising max IOB above 0 and gradually lowering BG targets = 优化闭环，逐渐增加活性胰岛素IOB的最大值，并逐渐降低血糖的目标值
8 Adjust basals and ratios if needed, and then enable auto-sens = 必要时调整基础率和比率，然后启用 Autosens (app since 2026-11-28)
9 Enabling additional features for daytime use, such as SMB = 在白天启用额外的功能，例如微型大剂量 SMB
10 Enabling automation = 启用自动化 (app since 2026-11-28)
Quote these as on screen when the wiki names an objective.

To check:
- a native reviewer should confirm 您, the spacing rule, 主界面, 自动化, 输注管路, 小工具 and 卡片.

## Page titles (2026-11-28)
The H1 follows the English H1 on Crowdin (it can be older than the docs repo). Link texts whose
English names the page use this title; toctree entries on the start page translate their own short
English with the same words. Approved H1s were kept as they are.
- GettingHelp/ProfileTuning.md = 调整 AAPS 配置文件 (H1 "Tweaking the AAPS' Profile"); link text and
  toctree "Profile tuning guide" = 配置文件调整指南
- Maintenance/V4Changes.md = AAPS v4 中的变化 (not "AAPS v4 的变化", not "AAPS v4 更新内容")
- Maintenance/EndOfLife.md = 版本终止日期 (not 停止支持)
- GettingHelp/WhereCanIGetHelp.md = 我可以在哪里获得帮助？ (link "Where can I get help" = 我可以在哪里获得帮助)
- GettingHelp/BluetoothTroubleshooting.md = 蓝牙相关问题 (H1 "Bluetooth related issues"); toctree
  "Bluetooth troubleshooting" = 蓝牙故障排除
- GettingHelp/GeneralTroubleshooting.md = 故障排除 (approved); troubleshooting = 故障排除, not 故障排查
- SettingUpAaps/WebInstaller.md = AAPS 网页安装器 (not 网页安装程序)
- RemoteFeatures/ClientMasterControl.md = 主机 ↔ 客户端控制（已签名的远程控制）; short form 主机 ↔ 客户端控制
- SettingUpAaps/ChangeAapsConfiguration.md = 修改 AAPS 配置 (not 更改 AAPS 的配置)
- SettingUpAaps/YourAapsProfile.md = 您的 AAPS 配置文件 (H1 changed from 你的AAPS配置文件 on 2026-11-28)
  (never 个人资料).
- WearOS/WearOsSmartwatch.md = 在您的 Wear OS 手表上设置 AAPS
- SettingUpAaps/ConfigBuilder.md = 配置（配置构建器）
- Maintenance/ReleaseNotes.md = 发布说明 (not 版本说明, not 版本更新日志)
- RemoteFeatures/SMSCommands.md = 短信指令 (not 短信命令, not SMS命令)
- RemoteFeatures/RemoteMonitoring.md = 远程监控 (not 远程监测)
- RemoteFeatures/FollowingOnly.md: toctree "Following Only" = 仅跟踪
- DailyLifeWithAaps/CobCalculation.md = 活性碳水（COB）计算
- DailyLifeWithAaps/ProfileSwitch-ProfilePercentage.md = 配置文件切换与配置文件百分比
- DailyLifeWithAaps/QuickWizards.md = 快速向导（一键大剂量）; DailyLifeWithAaps/Scenes.md = 情景（情景预设）;
  DailyLifeWithAaps/QuickLaunch.md = 快速启动器（主界面快速操作工具栏）; DailyLifeWithAaps/Widgets.md = 主屏幕小部件
- DailyLifeWithAaps/Food.md = 食物（您的食物数据库）; DailyLifeWithAaps/GlobalSearch.md = 全局搜索
- DailyLifeWithAaps/PumpsAndCannulas.md = 泵和输注导管; Maintenance/Reviewing.md = 查看您的数据
- DailyLifeWithAaps/TimezoneTraveling-DaylightSavingTime.md = 时区更改和夏令时
- SupportingAaps/StateOfTranslations.md = 应用和文档的翻译进度 (toctree 翻译进度)
- SettingUpAaps/BrowserBuildFork.md / Keystore / GoogleDrive / APK = 浏览器构建 – 第 N 步：…
  (第 1 步：创建您的 GitHub 复刻, 第 2 步：创建您的签名密钥库, 第 3 步：授权 Google Drive, 第 4 步：构建 APK)
- SettingUpAaps/BrowserBuildO1.md = 选项 1 – 生成新的密钥库; BrowserBuildO2.md = 选项 2 – 上传您现有的密钥库
- AdvancedOptions/BrowserBuildCherryPick.md = 浏览器构建：挑选（cherry-pick）提交
- GettingHelp/BrowserBuildTroubleshooting.md = 浏览器构建：故障排除
- GettingHelp/ReinstallAaps.md = 使用新的密钥库重新安装 AAPS
- SettingUpAaps/CLIBuild.md = 命令行构建说明; SettingUpAaps/ComputerBuild.md = Android Studio 构建
- RemoteFeatures/AapsClient.md = AAPSClient 应用
- DailyLifeWithAaps/Automations.md = 自动化 (H1, its master and the toctree changed from 自动操作 on 2026-11-28)
- xDrip+ labels in the wiki: Chinese, as in the approved xDrip page (设置, 较少使用设置, 应用间设置,
  识别接收器, 蓝牙设置, 硬件数据源, 系统状态, 启动传感器). These are guesses of the xDrip+ Chinese UI.
- Insight pump menus (the pump screen): English as on the pump with Chinese in brackets,
  e.g. Menu（菜单）> Settings（设置）> Communication（通讯）.

## Wiki terms (2026-11-28)
Collected from the term lists of the wiki pages translated on 2026-11-28. Terms that are already
above are not repeated. Where two pages used different words, the app label won, then the word used
most; "(was also: X)" names the other form, so a later pass can search for it. "(guess, check on a
device)" marks words of another app's or phone's UI that nobody has seen on a device. "(app)" means
the word is the app's zh-CN string.

### Style rules and decisions
- xDrip+ labels follow the xDrip+ Chinese UI, in the style of the approved xDrip page (see "Page
  titles" above). Do not leave them English (was also: "xDrip labels stay English" on one page).
  They are still guesses until someone checks a phone with xDrip+ in Chinese.
- Automation = 自动化 everywhere: plugin name, Manage sheet item, page title and prose (app changed
  2026-11-28). Do not quote 自动操作 any more.
- Bold must not end right after full-width punctuation: Markdown does not close `**` when a Chinese
  character follows `：**`. Put the colon (and other ，。！？) outside the bold: `**注意**：` not
  `**注意：**`.
- In zh-CN, many approved strings have a newer, unapproved suggestion from 2026-02-01 or earlier
  that is wrong text (the text of a neighbour string, or several sentences joined). Never
  bulk-approve "the newest". Approve a newer suggestion only when it was written today and was
  checked; otherwise keep the approved text.
- A driver with no zh-CN app strings yet (AP550): English label in bold, Chinese in brackets,
  e.g. **Pump History**（泵历史）.
- GitHub UI labels (Settings, Secrets and variables, Actions, New repository secret, Name, Secret,
  Add secret, Run workflow): English in bold.
- Plugin names that are product names are quoted as the app shows them: **Open Humans**, **DanaR**,
  **Dana-i/RS**, Medtrum = **移宇** (app medtrum); prose keeps the brand (Medtrum, DanaR).
- Wear plugin: **手表** on screen (app wear); in prose 手表（Wear）插件.
- Release dates: 2025年8月13日 (Chinese date format).

### UI parts (AAPS screens)
- sheet = 面板; bottom sheet = 底部面板
- Treatments sheet = 治疗面板; Scenes sheet = 情景面板
- Manage sheet = 管理面板 (was also: 管理 面板)
- chip = 标签; target chip = 目标标签; running mode chip = 运行模式标签
- Local / Cloud (chips) = 本地 / 云 (app chip_local, chip_cloud)
- bottom navigation = 底部导航栏
- navigation drawer = 侧边导航菜单
- pop-up = 弹出框
- tooltip = 提示框
- banner (active scene) = 横幅
- overflow menu = 溢出菜单
- drag handle = 拖动手柄
- chevron = 箭头图标
- folded row = 折叠行
- status row = 状态行; expanded status panel = 展开的状态面板
- notification bubble = 通知气泡
- card carousel = 卡片轮播; preset carousel = 预设轮播; tile carousel (Wear OS) = 卡片轮播
- status card = 状态卡片; date card = 日期卡片; connection card = 连接卡片
- QuickLaunch toolbar / Quick Launch bar = 快速启动器工具栏
- quick-action toolbar = 快速操作工具栏
- quick-action button = 快速操作按钮 (app QuickLaunch description) (was also: 快捷操作按钮)
- catalog (QuickLaunch) = 目录
- shortcut = 快捷方式
- action bar = 操作栏
- search bar = 搜索栏
- section (of a settings screen) = 部分; Section A … J = A 部分 … J 部分
- tab (screen tab or browser tab) = 标签页 (app driver tab 驱动标签页) (was also: 选项卡)
- Actions tab (v3) = “手动操作”标签页
- greyed out = 变灰
- tick (check mark) = 对勾
- dotted line (prediction) = 点线
- Carbs dialog = 碳水化合物对话框
- time block (profile editor) = 时间段
- schedule (IC / ISF / BAS / TARG in the profile) = 时间表
- built-in preset / custom preset = 内置预设 / 自定义预设
- Reorder = 重新排序 (app reorder)
- Revert to defaults = 恢复为默认值 (app); ↺ Revert = ↺ 恢复
- ACTIVE (profile or insulin card badge) = 激活 (app active_profile_indicator)
- Activate (button) = 激活 (app activate_label)
- Reuse 80% 0h = 重新使用80% 0小时 (app reuse_profile_pct_hours)
- Open plugin = 打开插件 (app open_plugin)
- Perform (open loop) = 执行 (app loop_accept_perform)
- Proposed (wizard result) = 建议值
- global search = 全局搜索; Recent searches = 最近搜索 (app)
- mobile icon (record synced from the master) = 手机图标
- slot (tile) = 位置; complication slot = 小工具位置

### Settings and other app labels
- General (category) = 一般 (app configbuilder_general)
- Constraints = 约束条件 (app)
- Absorption settings = 食物吸收设置 (app); Absorption cutoff = 吸收截止时间 (app)
- Status lights = 状态指示灯 (app)
- Show notes in dialogs = 在对话框中显示备注 (app)
- Send status to xDrip+ = 发送状态至 xDrip+ (app)
- Bolus percentage = 大剂量百分比
- Protection timeout = 保护超时
- Safety (settings section) = 安全性
- Settings protection = 设置保护 (app); Protection = 保护 (app)
- Cloud Directory = 云目录; Select Storage Type = 选择存储类型; AAPS directory = AAPS目录 (as on screen)
- Override Do Not Disturb mode = 覆盖勿扰模式
- Wear control = 穿戴控制 (app pref_title_wear_control)
- Complications watchface = 小工具表盘 (app wear_pushed_watchface_wfs)
- Custom watchface = 自定义表盘 (app wear_pushed_watchface_cwf)
- Watchface installed on watch = 表盘已安装到手表 (app)
- watch face editor = 表盘编辑器 (app)
- External Companion Apps = 外部配套应用 (app tizen)
- AAPS Snooze Alert = AAPS 警报延后 (app snooze_alert)
- Mute 5 min (watch) = 静音 5 分 (app phone_alarm_mute)
- eat reminder = 进餐提醒; on-screen title "Time to eat" = 吃饭时间
- running mode picker = 运行模式选择器
- Bolus wizard settings = 大剂量向导设置; Default temp targets = 默认临时目标 (no app string found)
- Insulin settings = 胰岛素设置 (app insulin_management)
- Insulin nickname = 胰岛素昵称 (app); nickname = 昵称; insulin editor = 胰岛素编辑器
- Load peak from = 载入峰值来源 (app)
- Add new insulin = 新增胰岛素 (app a11y_add_new_insulin)
- Will be activated / Currently active = 将被激活 / 当前已激活 (app)
- Insulin change failed = 胰岛素变更失败 (app)
- Pregnant (patient type) = 孕妇 (app)
- No calibration / Linear calibration = 无需校准 / 线性校准 (app)
- calibration pair = 数值对
- Permissions Required = 需要权限; Grant (button) = 允许
- Battery Optimization (setup wizard) = 电池优化
- Nightscout data acceptance = Nightscout 数据接收
- Instance name = 实例名称
- Ongoing status (notification channel) = 持续状态 (app ongoing_channel_name)
- BG sources (app): Unscented Kalman Filter = 无迹卡尔曼滤波器; Syai/Ottai = Syai/欧态;
  MM640g = 美敦力640g; NSClient BG = NSClient 血糖
- Configuration > Pump = 配置 > 胰岛素泵 (app configbuilder_pump)
- Pump (Manage sheet item) = 胰岛素泵 (app pump_management)
- Pump Battery Change = 泵电池更换 (app)
- Purge all data (Tidepool) = 清除所有数据 (app)
- Also replace pump settings = 同时替换泵设置 (app)
- Decrypt & Review = 解密和审查 (app)
- Unattended Settings Export = 无人值守设置导出 (app)
- Enable automated settings export = 启用自动设置导出 (app)
- settings file = 设置文件
- Max daily safety multiplier = 最大日基础率安全倍数 (app)
- Current basal safety multiplier = 当前基础率安全倍数 (app)
- Bolus snooze DIA divisor = 大剂量延迟胰岛素作用时长除数 (app)
- SMB interval = SMB 间隔 (app pref_title_smb_frequency, changed 2026-11-28; was 短信间隔)
- advanced filtering = 高级过滤 (app smbalwaysdisabled, changed 2026-11-28) (was also: 高级筛选)
- Prime amount = 充盈量
- TDD Bolus / TDD Basal = 大剂量 TDD / 基础率 TDD (TDD Total is above)
- Careportal events = 护理记录事件
- Autosens min / max / period = Autosens 最小值 / Autosens 最大值 / Autosens 周期
- I:C ratio (exam texts) = 碳水系数（I:C）
- Loop candidate / Loop status: / Comments: (pump list in the wiki) = 闭环候选 / 闭环状态： / 备注：

### Automation, scenes, remote control
- Preconditions = 前置条件
- Stop processing = 停止处理
- "Actions:" label (automation rule) = 操作： (as on screen; one action is still 动作)
- chain into (another scene) = 衔接到
- end action (scene) = 结束动作
- Scene tile (Wear OS) = 情景卡片
- signed command = 已签名的命令 (app)
- pairing secret = 配对密钥 (app)
- pairing offer = 配对请求 (app)
- Nightscout token = Nightscout 令牌 (app); admin token = 管理员令牌 (app); own Nightscout token = 自己的 Nightscout 令牌 (app)
- QR code = 二维码 (app)
- kill-switch = 总开关
- cap (the master limits an action) = 限制
- replay (attack) = 重放
- relay (commands to the master) = 转发
- follow (a person, client role) = 关注
- Admin tools (Nightscout) = **Admin tools**（管理工具）
- SMS Remote Service = 短信远程服务
- announce carbs = 录入碳水化合物

### Algorithm and therapy words
- compression low = 压迫性低值（compression low）
- boosted SMB = 增强 SMB
- iob threshold / iobTH = iob 阈值 / iobTH
- Effect on Blood Glucose (EBG) = 对血糖的影响（EBG）
- sensitivity ratio = 灵敏度比率
- hard limit = 硬限制; hard-coded limits = 硬编码限制
- Weights (AutoISF) = 权重
- experimental = 实验性
- decay (carbs) = 衰减
- Start IOB / End IOB = 开始时的 IOB（Start IOB） / 结束时的 IOB（End IOB）
- Start insulin / End insulin = 开始胰岛素（Start insulin） / 结束胰岛素（End insulin）
- Time In Tight Range (TITR) = 严格目标范围内时间（TITR）
- total base basal (TBB) = 总基础量（TBB）
- AID / Automated Insulin Delivery = 自动胰岛素输注（AID）
- OS-AID = 开源自动胰岛素输注（OS-AID）
- CSF / carb sensitivity factor = 碳水敏感系数（CSF）
- FGM / Flash Glucose Monitor = 瞬感血糖监测（FGM）
- Adjustment Factor (DynISF, in prose) = 调整系数 (the app label is 动态 ISF 调整系数, see App fixes)
- sensor noise = 传感器噪声
- International Units (IU) = 国际单位（IU）; Real IU = 实际 IU
- Concentrated Units (CU) = 浓缩单位（CU）
- modified profile = 修改后的配置文件
- external bolus = 外部大剂量
- mental model = 思维方式
- diluted insulin = 稀释胰岛素
- insulin pen = 胰岛素笔
- MDI equipment = 每日多次注射（MDI）用具

### Pumps
- pump screen = 泵界面
- tube pump / tube-based pumps = 有管路的泵
- tubeless pumps = 无管路泵 (was also: 无管泵; two pages each, 无管路泵 matches 有管路的泵)
- pod session = Pod 会话 (app uses 贴片会话 for a patch) (was also: Pod 使用周期)
- patch session = 贴片会话 (app can_export_settings)
- pod communication device / communication device (RileyLink and similar) = 通讯设备 (app uses 通讯) (was also: Pod 通信设备)
- grace period = 宽限期
- hard end (pod) = 硬性终止 (app Pod Hard End)
- beep (verb, prose) = 蜂鸣; a beep (noun) = 蜂鸣声 (app EOPatch, Medtrum) (was also: 蜂鸣音; Omnipod labels say 蜂鸣音, quote them as on screen)
- needle cap = 针盖 (app Omnipod activation text) (was also: 针帽)
- fill syringe = 填充注射器 (app Omnipod activation text) (was also: 注药针筒)
- basal correction = 基础率校正 (app)
- pulse (pod) = 脉冲
- screamer = “尖叫器”（screamer）; screaming pod = 发出持续尖叫警报的 Pod
- pairing code / Bluetooth passkey = 配对码
- pair wizard = 配对向导
- Pump alarms / Pump prompts = 泵警报 / 泵提示
- occlusion = 堵塞
- pipeline detachment = 管路脱落
- AP550 overview screen (the driver's own screen, not the AAPS main screen) = AP550 概览界面
- Doctors menu (Dana pump) = 医生菜单（Doctors menu）
- Timezone traveling = 跨时区旅行 (was also: 时区旅行)
- EOPatch: needle action lever = 针头操作杆; insulin fill port = 胰岛素注入口
- Medtrum: pump base = 泵底座 (app remove_base_discard_patch) (was also: 泵基座, 泵底板 in approved wiki);
  Medtrum pump settings = Medtrum 泵设置 (app); Medtrum pump screen = 移宇泵界面; safety lock = 安全锁;
  needle button = 针头按钮
- Omnipod 5: controller = Omnipod 5 控制器; personal certificate = 个人证书; Import certificate = 导入证书;
  Fields (DASH anchor) = 字段
- Equil: base plate = 底板; Purge air = 排除空气 (app); Wake and Tune Up = 唤醒和调整 (app); tune-up = 调整

### CGM
- trusted BG data source = 可信的血糖数据来源
- backfill = 回填
- applicator (sensor) = 敷贴器
- Reader (Libre reader device) = 读取器
- NFC scan = NFC 扫描; 3rd party NFC scanning device = 第三方 NFC 扫描设备
- bridge (NFC to Bluetooth) = 桥接器
- private shared key = 私有共享密钥
- patched app = 修改版应用
- companion app = 配套应用 (app tizen 外部配套应用) (was also: 伴侣应用)
- standalone (watch) = 独立（手表）
- xDrip+ (all guess, check on a device): hamburger menu = 汉堡菜单; main screen = 主界面（Overview）;
  collector = 采集器（collector）; follower mode = 关注者模式; preemptive restart = 预防性重启;
  data source "Companion App" = **Companion App**（配套应用）

### Build and setup
- commit (git) = 提交（commit）; cherry-pick a commit = cherry-pick 一个提交 (page title: 挑选（cherry-pick）)
- GitHub Actions: run = 运行; job = 作业; step = 步骤; re-run the build = 重新运行构建
- build variant = 构建变体 (was also: 变体)
- key (signing key) = 密钥; key alias = 别名
- setup page = 设置页面; preparation page / preparation file = 准备页面 / 准备文件
- Option 1 / Option 2 = 选项 1 / 选项 2; Step N = 第 N 步; Step N – … = 第 N 步 – …
- Computer (device choice) = 电脑
- refresh token (Google) = 刷新令牌; Google refresh token expired = Google 刷新令牌已过期
- Google Drive Auth (link text) = Google Drive 授权
- plain-text version = 纯文本版本
- Assets (GitHub release list) = Assets (English, as on GitHub)
- notarized (Apple) = 公证（notarized）
- GitHub account = GitHub 账户
- two-factor authentication = 双重身份验证
- dev build / release build = 开发版本 / 发布版本; master release = master 版本
- web installer = 网页安装器
- USB debugging = USB 调试; data-capable USB cable = 支持数据传输的 USB 数据线
- package name = 软件包名称
- side-load = 侧载
- archived copy = 存档副本
- Android developer verification = Android 开发者验证; advanced flow = 高级流程; limited distribution account = 有限分发账号
- AAPS Builder setup page labels (must match the setup page translation):
  - I already have a keystore = 我已有密钥库
  - Create a new key = 创建新密钥
  - Keystore file = 密钥库文件
  - Keystore password = 密钥库密码
  - Key alias = 密钥别名
  - Key password is the same as the keystore password = 密钥密码与密钥库密码相同
  - Check and continue = 检查并继续
  - Keystore OK! Continue with step 3. = 密钥库正常！请继续第 3 步。
  - Create key = 创建密钥; Key created = 密钥已创建
  - Download backup (aaps-keystore.jks) = 下载备份（aaps-keystore.jks）
  - Your repository: = 您的仓库：; Name of your repository = 您的仓库名称
  - Create my private repository = 创建我的私有仓库
  - Your GitHub username = 您的 GitHub 用户名; ✓ GitHub user found = ✓ 已找到 GitHub 用户
  - No GitHub user with this name = 没有使用此名称的 GitHub 用户
  - Go back to the setup page tab = 返回设置页面标签页
  - Open the secrets page = 打开 secret 页面; Copy name = 复制名称; Copy secret = 复制 secret
  - Open the build page = 打开构建页面; Open my builds = 打开我的构建
  - Connect Google Drive = 连接 Google Drive; Paste the copied address here = 在此粘贴复制的地址
  - Get GDRIVE_OAUTH2 = 获取 GDRIVE_OAUTH2; GDRIVE_OAUTH2 is ready = GDRIVE_OAUTH2 已就绪
  - Updating your copy = 更新您的副本
  - Open the newest workflow = 打开最新的工作流; Open my workflow file = 打开我的工作流文件

### Phone and system words (all guess, check on a device)
Android menu names differ by phone maker and Android version; write "例如" in prose.
- Android: Notification access = 通知使用权; Allow notification access = 允许通知使用权
- Android: Controlled by Restricted Setting = 受限制的设置控制; Allow restricted settings = 允许受限制的设置
- Android: App info = 应用信息; Force stop = 强行停止; Storage = 存储; Clear cache = 清除缓存
- Android: Nearby devices (permission) = 附近的设备
- Android: Apps = 应用; See all apps = 查看全部应用; Show system = 显示系统应用
- Android: Unrestricted (battery) = 不受限制 (was also: 无限制); Not optimized = 未优化
- Android: App battery usage = 应用的电池用量 (was also: 应用电池用量); Allow background usage = 允许后台使用
- Android: battery optimization = 电池优化; battery savings = 电池节能
- Android: USE THIS FOLDER = 使用此文件夹
- Android: Open by default = 默认打开; Open supported links = 打开支持的链接
- Android: Allow from this source = 允许来自此来源的应用; Apps from unverified developers = 来自未经验证的开发者的应用 (Android wording not shipped yet)
- Android: Play Protect "Install anyway" = 仍然安装; Google Play Protect = Google Play 保护机制
- Android: About phone = 关于手机; Build number = 版本号; Always allow from this computer = 始终允许使用这台计算机进行调试
- Android: wireless debugging = 无线调试; ADB debugging = ADB 调试; Pair new device = 配对新设备
- Android: widget picker = 小部件选择器; resize handles = 控制点
- Android: recent apps = 最近任务
- Watch: Always-on display = 息屏显示; stock watchface = 原厂表盘
- Huawei / EMUI: Settings > Apps > Apps = 设置 > 应用 > 应用管理; Special access = 特殊访问权限;
  Battery optimization = 电池优化; All apps = 所有应用; Don't allow = 不允许
- Huawei / EMUI: App launch = 应用启动管理; Manage automatically = 自动管理; Manage manually = 手动管理;
  Auto-launch = 允许自启动; Secondary launch = 允许关联启动; Run in background = 允许后台活动
- Huawei / EMUI: Power saving mode = 省电模式; Ultra power saving = 超级省电; Honor = 荣耀（Honor）
- Google account: Security = 安全性; Your connections to third-party apps & services = 您与第三方应用和服务之间的关联;
  See details = 查看详情; Delete all = 全部删除; Remove all access = 移除所有访问权限
- time zone = 时区; daylight saving time (DST) = 夏令时（DST）

### More page titles (not in "Page titles" above)
- AdvancedOptions/InsulinConcentration.md = 胰岛素浓度
- CompatibleCgms/DexcomG7.md = Dexcom G7、ONE+ 和 Stelo; CompatibleCgms/DexcomG6.md = Dexcom G6 和 ONE (approved)
- CompatibleCgms/Libre2MinimalL00per.md = 如何设置 FSL 2 和 OOP2，在 xDrip 中使用原生蓝牙连接
- CompatibleCgms/Juggluco.md = Juggluco 设置
- CompatibleCgms/CgmNightscoutUpload.md = 上传到 Nightscout 的其他 CGM
- CompatibleCgms/MM640g.md = MM640g 或 MM630g
- CompatiblePhones/Huawei.md = 如何设置华为手机
- CompatiblePumps/AP550-Insulin-Pump.md = AP550 胰岛素泵
- CompatiblePumps/Equil5.3.md = Equil (kept)
- SettingUpAaps/BrowserBuildAapsBuilder.md = 使用 AAPS Builder 进行浏览器构建
- SettingUpAaps/BrowserBuildAapsBuilderSetup.md = AAPS Builder 设置页面
- SettingUpAaps/BrowserBuildO1Computer.md = 选项 1 · 电脑 – 生成新的密钥库
- SettingUpAaps/BrowserBuildO1iPhone.md = 选项 1 · iPhone / iPad – 生成新的密钥库
- SettingUpAaps/BrowserBuildO2Computer.md = 选项 2 · 电脑 – 上传您现有的密钥库
- Maintenance/UpdateToNewVersion.md, link text "update manual" = 更新手册
- Maintenance/UpdateBrowserBuild.md, link text "Update with a browser (fork)" = 使用浏览器更新（复刻）
- TimezoneTraveling-DaylightSavingTime.md#timezone-traveling-with-pumps, link text = 泵的跨时区旅行

### Other forms replaced on 2026-11-28 (search for these in uploaded wiki strings)
The app label or the page title above won over these words, which some pages used today:
- Automation: 自动操作 -> 自动化
- Site Rotation: 部位轮替 -> 部位轮换
- Change smoothing: 更改平滑, 变化平滑 -> 更改平滑方法
- Activate insulin: 启用胰岛素 -> 激活胰岛素
- Activate Patch: 激活Patch -> 激活贴片
- Fill Pod: Fill 填充Pod -> 填充 Pod
- Open Humans: 开源人类项目 -> Open Humans
- DanaR plugins: 丹纳R, 丹纳R 韩版, 丹纳Rv2 -> DanaR, DanaR 韩版, DanaRv2
- Communication: 通迅 -> 通讯
- History browser: 历史浏览器 -> 历史浏览
- link texts: Maintenance/EndOfLife.md 停止支持 -> 版本终止日期; Maintenance/V4Changes.md AAPS v4 的变化
  -> AAPS v4 中的变化; SettingUpAaps/WebInstaller.md AAPS 网页安装程序 -> AAPS 网页安装器;
  SettingUpAaps/ChangeAapsConfiguration.md 更改 AAPS 的配置 -> 修改 AAPS 配置;
  RemoteFeatures/ClientMasterControl.md 签名远程控制, 主机 / 客户端控制 -> 已签名的远程控制, 主机 ↔ 客户端控制;
  GettingHelp/WhereCanIGetHelp.md 在哪里可以获得帮助, 在哪里获得帮助, 获取帮助 -> 我可以在哪里获得帮助？;
  GettingHelp/GeneralTroubleshooting.md 常规故障排除 -> 故障排除;
  WearOS/WearOsSmartwatch.md Wear OS 智能手表 -> 在您的 Wear OS 手表上设置 AAPS

## Added 2026-12-25

- Compatible phones (wiki page title) = 兼容的手机
- Food is shared through Nightscout (wiki heading) = 食物通过 Nightscout 共享
- Overview watchface = 主界面表盘
- Glucose circle (watch) = 血糖圆圈
- Insulin now (watch) = 当前胰岛素
- %1$s copy %2$d = %1$s 副本 %2$d
