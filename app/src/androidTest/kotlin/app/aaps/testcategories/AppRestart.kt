package app.aaps.testcategories

/**
 * Marks the app restart test of a [ShardD] class: it needs two instrumentation runs, `-e killRestart 1` and `2`, because
 * only a new run has a new process. CI finds the test by this annotation (`.circleci/scenario-worker.sh`), so each
 * class has exactly one.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class AppRestart
