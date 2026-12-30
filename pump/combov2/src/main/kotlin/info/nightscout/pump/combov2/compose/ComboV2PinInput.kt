package info.nightscout.pump.combov2.compose

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.insert
import info.nightscout.comboctl.base.PAIRING_PIN_SIZE

/** Keeps only the digits of what is typed, and no more than the pairing PIN has. */
internal val PinDigitsOnly = InputTransformation {
    val typed = asCharSequence().toString()
    val digits = typed.filter { it.isDigit() }.take(PAIRING_PIN_SIZE)
    if (digits != typed) replace(0, length, digits)
}

/** Shows the 10 digits as `xxx xxx xxxx`, as the pump does on its display. The field itself holds the digits only. */
internal val PinInGroups = OutputTransformation {
    if (length > 6) insert(6, " ")
    if (length > 3) insert(3, " ")
}
