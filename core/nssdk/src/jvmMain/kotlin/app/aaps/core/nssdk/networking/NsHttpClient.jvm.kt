package app.aaps.core.nssdk.networking

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp

/**
 * JVM and Android engine: **OkHttp**.
 *
 * The app already ships OkHttp for other things, so using it here adds Ktor's own layers rather than
 * a second HTTP stack - which was the point of choosing this engine over CIO.
 *
 * The logging interceptor is OkHttp's, which is why request logging lives in the actual rather than
 * in the shared configuration. An Apple target would install Darwin here and log differently.
 */
internal actual fun nsHttpClient(
    logging: Boolean,
    logger: (String) -> Unit,
    configure: HttpClientConfig<*>.() -> Unit
): HttpClient = HttpClient(OkHttp) {
    configure()
    if (logging) {
        engine {
            addInterceptor { chain ->
                val request = chain.request()
                val url = hideAccessToken(request.url.toString())
                logger("--> ${request.method} $url")
                val response = chain.proceed(request)
                logger("<-- ${response.code} $url")
                response
            }
        }
    }
}

/**
 * The address without the secret part of the access token, for the log.
 *
 * The call that refreshes the login has the access token in its path: see `NsAuth.refreshUrl`. People share their
 * logs, and a person who has the token can log in to that Nightscout.
 *
 * A token is the short name of the subject and a digest, as in `abbrev-0123456789abcdef`. The name stays, so the log
 * shows which token was used. Anything that does not look like that is hidden as a whole.
 */
private fun hideAccessToken(url: String): String = url.replace(ACCESS_TOKEN_IN_PATH, "$1***")

private val ACCESS_TOKEN_IN_PATH = Regex("(/authorization/request/(?:[^-/?#]+-(?=[0-9a-f]{16}(?:[/?#]|$)))?)[^/?#]+")
