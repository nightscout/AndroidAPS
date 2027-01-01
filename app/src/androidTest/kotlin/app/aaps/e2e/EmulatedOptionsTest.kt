package app.aaps.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.core.interfaces.configuration.ExternalOption
import app.aaps.di.EmulatedOptions
import app.aaps.di.ResetGraphRule
import app.aaps.di.testGraphs
import app.aaps.testcategories.ShardB
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * [EmulatedOptions] turns on only the options a test asks for. If it turned on all of them, every test would run with
 * every emulator and engineering mode on, and a pump test could pass on the wrong pump.
 */
@RunWith(AndroidJUnit4::class)
@ShardB
class EmulatedOptionsTest {

    @get:Rule val rules: RuleChain = RuleChain.outerRule(RetryRule()).around(ResetGraphRule())

    @Before
    fun setUp() {
        EmulatedOptions.enabled = setOf(AskedOption)
    }

    @After
    fun tearDown() {
        EmulatedOptions.enabled = emptySet()
    }

    @Test
    fun optionsNotAskedForStayOff() {
        // No AAPS directory is granted in the test process, so the real file lookup finds nothing.
        val options = testGraphs.config.externalOptions
        assertThat(options).isNotEmpty()
        assertThat(options.filter { testGraphs.config.isEnabled(it) }).isEmpty()
        assertThat(testGraphs.config.isEnabled(AskedOption)).isTrue()
    }

    /** An option of no driver, so that this test needs none. */
    private object AskedOption : ExternalOption {

        override val filename = "asked_by_emulated_options_test"
    }
}
