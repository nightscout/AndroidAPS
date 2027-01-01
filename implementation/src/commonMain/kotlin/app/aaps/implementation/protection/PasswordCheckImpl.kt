package app.aaps.implementation.protection

import app.aaps.core.interfaces.protection.PasswordCheck
import app.aaps.core.interfaces.protection.PasswordHasher
import app.aaps.core.interfaces.protection.PasswordRequest
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Publishes the prompt; `PasswordCheckHost` draws it.
 *
 * This used to build an `android.app.Dialog` around a `ComposeView`, with a hand written
 * `LifecycleOwner`/`ViewModelStoreOwner`/`SavedStateRegistryOwner` to satisfy the view tree, and a
 * 100 ms delay after every dismissal so the caller's callback ran once the window was gone. All of
 * that was the cost of starting Compose from outside a composition. Publishing a request instead
 * removes the dialog, the owner, the delay and the `Context` - the decisions about what a password
 * MEANS all stay here.
 */
// Must be a singleton, not @Reusable: the caller that asks for a password and the host that draws it
// have to see the same [request] flow.
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class PasswordCheckImpl(
    private val preferences: Preferences,
    private val passwordHasher: PasswordHasher
) : PasswordCheck {

    private val _request = MutableStateFlow<PasswordRequest?>(null)
    override val request: StateFlow<PasswordRequest?> = _request.asStateFlow()

    private fun dismiss() {
        _request.value = null
    }

    override fun queryPassword(
        label: TextRef,
        preference: StringPreferenceKey,
        ok: ((String) -> Unit)?,
        cancel: (() -> Unit)?,
        fail: (() -> Unit)?,
        pinInput: Boolean
    ) {
        val password = preferences.get(preference)
        if (password == "") {
            ok?.invoke("")
            return
        }

        _request.value = PasswordRequest(
            label = label,
            pinInput = pinInput,
            onConfirm = { enteredPassword ->
                if (passwordHasher.checkPassword(enteredPassword, password)) {
                    dismiss()
                    ok?.invoke(enteredPassword)
                } else {
                    // Deliberately does NOT dismiss: a wrong password leaves the prompt up so the
                    // user can try again, exactly as before.
                    val error = if (pinInput) CoreUiStrings.wrongpin else CoreUiStrings.wrongpassword
                    _request.update { it?.copy(error = error) }
                    fail?.invoke()
                }
            },
            onCancel = {
                dismiss()
                cancel?.invoke()
            }
        )
    }
}
