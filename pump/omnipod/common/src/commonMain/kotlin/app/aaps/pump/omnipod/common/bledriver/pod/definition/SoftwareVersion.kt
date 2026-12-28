package app.aaps.pump.omnipod.common.bledriver.pod.definition

import kotlinx.serialization.Serializable


@Serializable
data class SoftwareVersion(
    private val major: Short,
    private val minor: Short,
    private val interim: Short
) {

    override fun toString(): String {
        return "$major.$minor.$interim"
    }
}
