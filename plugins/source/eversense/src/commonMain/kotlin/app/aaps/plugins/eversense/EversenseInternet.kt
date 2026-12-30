package app.aaps.plugins.eversense

/** Whether the platform has a network configured for internet access. */
fun interface EversenseInternet {

    fun isAvailable(): Boolean
}
