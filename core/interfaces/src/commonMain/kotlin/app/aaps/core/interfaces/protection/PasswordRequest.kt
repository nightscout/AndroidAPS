package app.aaps.core.interfaces.protection

import app.aaps.core.keys.interfaces.TextRef

/**
 * A password prompt waiting to be shown: it asks for an existing password.
 *
 * [PasswordCheck] does not present anything itself. It publishes one of these and the UI - which
 * hosts `PasswordCheckHost` once, near its root - renders the dialog. That indirection is
 * what removes the Android `Context` from the contract: the old implementation built an
 * `android.app.Dialog` around a `ComposeView`, which needed an Activity to hang a window on and a
 * hand written lifecycle owner to satisfy the view tree. Rendering inside the composition that is
 * already running needs neither, and works the same on every platform.
 *
 * The callbacks carry the whole outcome, so the host stays dumb: it collects the password and reports
 * it back, and every decision about whether a password is CORRECT stays in the implementation.
 *
 * @param label title of the prompt
 * @param onConfirm receives what the user typed; the implementation compares it and decides whether that means `ok` or `fail`
 * @param onCancel invoked when the user backs out; the implementation turns this into the caller's `cancel`
 * @param error says why the last entry was refused; null until then
 */
data class PasswordRequest(
    val label: TextRef,
    val pinInput: Boolean,
    val onConfirm: (String) -> Unit,
    val onCancel: () -> Unit,
    val error: TextRef? = null
)
