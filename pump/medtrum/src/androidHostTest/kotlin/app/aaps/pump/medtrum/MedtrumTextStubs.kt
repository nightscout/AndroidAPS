package app.aaps.pump.medtrum

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.shared.tests.generatedTextResolver
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.whenever

/**
 * Gives a mocked [ResourceHelper] the real English text of the Medtrum strings.
 *
 * `stubTextRefResolution` of `TestBaseWithProfile` knows only five owners and throws for "medtrum". This stub is added
 * after it, so Mockito uses it for the Medtrum strings.
 */
fun stubMedtrumText(rh: ResourceHelper) {
    val medtrumText = generatedTextResolver("medtrum" to MedtrumStringsValues::textOf)
    doAnswer { medtrumText.gs(it.getArgument<TextRef>(0)) }
        .whenever(rh).gs(argThat<TextRef> { this is TextRef.Named && owner == "medtrum" })
}
