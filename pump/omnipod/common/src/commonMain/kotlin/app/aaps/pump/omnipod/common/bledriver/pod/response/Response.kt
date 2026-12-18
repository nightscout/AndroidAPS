package app.aaps.pump.omnipod.common.bledriver.pod.response


interface Response {

    val responseType: ResponseType
    val encoded: ByteArray
}
