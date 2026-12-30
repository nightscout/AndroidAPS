package app.aaps.core.data.pump.defs

/** Steps that change with the amount, for the pumps that have them. */
enum class DoseStepSize(val steps: List<DoseStep>) {

    ComboBasal(
        listOf(
            DoseStep(0.0, 1.0, 0.01),
            DoseStep(1.0, 10.0, 0.05),
            DoseStep(10.0, null, 0.1)
        )
    ),
    InsightBolus(
        listOf(
            DoseStep(0.0, 2.0, 0.05),
            DoseStep(2.0, 5.0, 0.1),
            DoseStep(5.0, 10.0, 0.2),
            DoseStep(10.0, null, 0.5)
        )
    ),
    InsightBasal(
        listOf(
            DoseStep(0.0, 5.0, 0.01),
            DoseStep(5.0, null, 0.1)
        )
    ),
    MedtronicVeoBasal(
        listOf(
            DoseStep(0.0, 1.0, 0.025),
            DoseStep(1.0, 10.0, 0.05),
            DoseStep(10.0, null, 0.1)
        )
    ),
    YpsopumpBasal(
        listOf(
            DoseStep(0.0, 1.0, 0.01),
            DoseStep(1.0, 2.0, 0.02),
            DoseStep(2.0, 15.0, 0.1),
            DoseStep(15.0, 40.0, 0.5)
        )
    )
}
