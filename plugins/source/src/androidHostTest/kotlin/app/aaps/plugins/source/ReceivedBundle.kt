package app.aaps.plugins.source

import android.os.Bundle
import app.aaps.shared.tests.BundleMock

/** What an inbox gives to a worker after one broadcast with these text extras. */
internal fun received(vararg extras: Pair<String, String>): List<Bundle> =
    listOf(BundleMock.mocked().apply { extras.forEach { (key, value) -> putString(key, value) } })
