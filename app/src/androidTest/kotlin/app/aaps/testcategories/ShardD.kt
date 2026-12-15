package app.aaps.testcategories

import java.lang.annotation.Inherited

/**
 * Marks the emulator scenarios of the drivers, pumps and CGMs, as **shard D**. Shard C leaves them out (`notAnnotation` lists A, B and D).
 *
 * [Inherited], and set on `AbstractPumpScenarioTest` and `AbstractCgmScenarioTest`, so every scenario class is in this
 * shard without a tag of its own. CI lists the classes of this shard and makes a work list of them
 * (`.circleci/scenario-worker.sh`): each class in parts, and its [AppRestart] test in two runs, the app restart that
 * needs a new process (see `.claude/skills/pump-emulator-scenarios/SKILL.md`). Every emulator takes items from that
 * list, so a new driver needs no CI change.
 */
@Inherited
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class ShardD
