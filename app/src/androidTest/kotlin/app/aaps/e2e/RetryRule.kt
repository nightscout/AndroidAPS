package app.aaps.e2e

import org.junit.internal.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.rules.Timeout
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.junit.runners.model.TestTimedOutException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Runs a failed test once more when the failure can come from a loaded emulator rather than from the code: a screen or
 * a state that did not show in time, or a screen object that changed under the test. On CI the emulators share the
 * machine, and a uiautomator look-up or a wait then times out now and then.
 *
 * A wrong result is never retried: an [AssertionError] (what Truth and JUnit checks throw) fails the test at once.
 * Retried, a real bug only passed now and then and cost three runs of a slow test, and it stayed hidden.
 * Assumption failures (skips) are never retried either.
 *
 * Each attempt, with its set up and tear down, has a time limit of [attemptLimit]. Every wait of a test has a limit of
 * its own, so an attempt that does not end in that time hangs somewhere: an Equil screen test once hung for 2.5 hours
 * in its second attempt and held the emulator. Such an attempt fails with [TestTimedOutException], whose stack trace
 * shows where the test thread was, and it is not retried: the stuck thread is only interrupted and can still run.
 *
 * Every retry is logged ("RetryRule: ... FAILED attempt", "... PASSED on attempt") and CI prints these lines after
 * each shard, so a test that passes only on its second try stays visible.
 */
class RetryRule(private val attempts: Int = 2, private val attemptLimit: Duration = ATTEMPT_LIMIT) : TestRule {

    override fun apply(base: Statement, description: Description): Statement {
        val limited = Timeout.builder().withTimeout(attemptLimit.inWholeMilliseconds, TimeUnit.MILLISECONDS).build().apply(base, description)
        return object : Statement() {
            override fun evaluate() {
                var lastError: Throwable? = null
                for (attempt in 1..attempts) {
                    try {
                        limited.evaluate()
                        if (attempt > 1) println("RetryRule: ${description.displayName} PASSED on attempt $attempt/$attempts")
                        return
                    } catch (ave: AssumptionViolatedException) {
                        throw ave // a skip, not a flake - never retry
                    } catch (wrong: AssertionError) {
                        println("RetryRule: ${description.displayName} FAILED, not retried (a wrong result): ${wrong.javaClass.simpleName}: ${wrong.message}")
                        throw wrong
                    } catch (hang: TestTimedOutException) {
                        println("RetryRule: ${description.displayName} FAILED, not retried (no end in $attemptLimit, attempt $attempt/$attempts)")
                        throw hang
                    } catch (t: Throwable) {
                        lastError = t
                        println("RetryRule: ${description.displayName} FAILED attempt $attempt/$attempts: ${t.javaClass.simpleName}: ${t.message}")
                        // Where it failed, so a flake that the retry hides can still be found.
                        t.stackTrace.filter { it.className.startsWith("app.aaps") }.take(8).forEach { println("RetryRule:     at $it") }
                    }
                }
                throw lastError ?: IllegalStateException("RetryRule: no attempts executed")
            }
        }
    }

    private companion object {

        /** Far above the longest test: a scenario at the real speed of the pump, with its set up and tear down. */
        val ATTEMPT_LIMIT = 20.minutes
    }
}
