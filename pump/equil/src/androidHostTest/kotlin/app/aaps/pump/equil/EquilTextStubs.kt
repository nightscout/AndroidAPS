package app.aaps.pump.equil

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.shared.tests.generatedTextResolver
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.whenever

/**
 * Gives a mocked [ResourceHelper] the real English text of the Equil strings.
 *
 * `stubTextRefResolution` of `TestBaseWithProfile` knows only five owners and throws for "equil". This stub is added
 * after it, so Mockito uses it for the Equil strings. A test that stubs one Equil string itself still gets its own text.
 */
fun stubEquilText(rh: ResourceHelper) {
    val equilText = generatedTextResolver("equil" to EquilStringsValues::textOf)
    doAnswer { equilText.gs(it.getArgument<TextRef>(0)) }
        .whenever(rh).gs(argThat<TextRef> { this is TextRef.Named && owner == "equil" })
}
