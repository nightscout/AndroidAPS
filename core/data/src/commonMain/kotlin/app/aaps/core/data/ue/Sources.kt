package app.aaps.core.data.ue

/**
 * The parts of the app that write into the user log. A driver is not in this list: it has a [DriverLogSource] of its own.
 */
enum class Sources : LogSource {
    TreatmentDialog,
    InsulinDialog,
    CarbDialog,
    WizardDialog,
    QuickWizard,
    ExtendedBolusDialog,
    TTDialog,
    ProfileSwitchDialog,
    LoopDialog,
    TempBasalDialog,
    CalibrationDialog,
    ConcentrationDialog,
    FillDialog,
    SiteRotationDialog,
    BgCheck,
    SensorInsert,
    BatteryChange,
    Note,
    Exercise,
    Question,
    Announcement,
    SettingsExport,
    Actions,            //From Actions plugin
    Automation,         //From Automation plugin
    Autotune,           //From Autotune plugin
    BG,                 //A BG source, when it is not known which one
    NSClientSource,
    Xdrip,
    Insulin,            //From Insulin plugin
    LocalProfile,       //From LocalProfile plugin
    Loop,               //From Loop plugin
    Maintenance,        //From Maintenance plugin
    NSClient,           //From NSClient plugin
    NSProfile,          //From NSProfile plugin
    Objectives,         //From Objectives plugin
    Pump,               //The pump, when it is not known which one
    MDI,
    SMS,                //From SMS plugin
    NfcCommands,        //From NFC Commands plugin
    Treatments,         //From Treatments plugin
    Wear,               //From Wear plugin
    Food,               //From Food plugin
    ConfigBuilder,      //From ConfigBuilder Plugin
    Overview,           //From OverViewPlugin
    Stats,              //From Stat Activity
    Aaps,               // MainApp
    BgFragment,
    Garmin,
    Scene,              //From Scene activation
    Database,           // for PersistenceLayer
    Unknown             //if necessary
    ;
}
