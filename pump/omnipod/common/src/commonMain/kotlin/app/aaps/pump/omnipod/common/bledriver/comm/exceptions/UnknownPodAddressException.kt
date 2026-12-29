package app.aaps.pump.omnipod.common.bledriver.comm.exceptions

/**
 * The phone cannot use the stored address of the pod, because the address came from another phone: a settings import
 * brought it. The pod must be found again by what it advertises.
 */
class UnknownPodAddressException(address: String) : FailedToConnectException(address)
