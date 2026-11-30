package dev.local.vizioremote.protocol

import okhttp3.HttpUrl

/** A host and port, never a user-supplied URL. Identity uses the normalized host, not DNS. */
class Endpoint(host: String, val port: Int = 7345) {
    val host: String
    internal val baseUrl: HttpUrl
    init {
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        require(host.isNotEmpty() && host.none { it.isWhitespace() || it in "/\\@?#%" }) { "Enter a hostname or IP, not a URL" }
        val bare = if (host.startsWith("[") && host.endsWith("]")) host.substring(1, host.length - 1) else host
        require(!bare.contains(':') || bare.count { it == ':' } >= 2) { "Enter port separately" }
        require(bare.contains(':') || bare.matches(Regex("[A-Za-z0-9.-]+"))) { "Invalid host" }
        if (!bare.contains(':')) {
            require(bare.length <= 253 && bare.removeSuffix(".").split('.').all {
                it.isNotEmpty() && it.length <= 63 && it.first().isLetterOrDigit() && it.last().isLetterOrDigit()
            }) { "Invalid hostname" }
            if (bare.all { it.isDigit() || it == '.' }) {
                require(bare.split('.').size == 4 && bare.split('.').all { it.toIntOrNull() in 0..255 }) { "Invalid IPv4 address" }
            }
        }
        baseUrl = HttpUrl.Builder().scheme("https").host(bare).port(port).build()
        this.host = baseUrl.host
    }
    override fun equals(other: Any?) = other is Endpoint && host == other.host && port == other.port
    override fun hashCode() = 31 * host.hashCode() + port
    override fun toString(): String = if (host.contains(':')) "[$host]:$port" else "$host:$port"
}

enum class RemoteKey(val codeset: Int, val code: Int) {
    UP(3, 8), DOWN(3, 0), LEFT(3, 1), RIGHT(3, 7), SELECT(3, 2), MENU(4, 8), BACK(4, 0), VOLUME_UP(5, 1), VOLUME_DOWN(5, 0)
}

/** In-memory challenge; values retain the JSON scalar types supplied by the TV. Never persist. */
class PairingChallenge(val requestToken: Any, val challengeType: Any) {
    init {
        require(validScalar(requestToken) && validScalar(challengeType)) { "Invalid challenge fields" }
    }
    override fun toString() = "PairingChallenge(redacted)"
    companion object {
        internal fun validScalar(value: Any) = value is String && value.isNotEmpty() || value is Number || value is Boolean
    }
}

enum class TvErrorKind { INVALID_PIN, AUTH_REJECTED, PERMISSION_DENIED, UNAVAILABLE, TIMEOUT, TLS, PROTOCOL, BUSY }

/** Messages are deliberately sanitized: no raw body, token, PIN, or untrusted STATUS.DETAIL. */
class TvException(val kind: TvErrorKind) : Exception(when (kind) {
    TvErrorKind.INVALID_PIN -> "The TV rejected the PIN. Check it and try again."
    TvErrorKind.AUTH_REJECTED -> "Authorization expired or was rejected. Pair again."
    TvErrorKind.PERMISSION_DENIED -> "The TV or network denied permission."
    TvErrorKind.UNAVAILABLE -> "The TV is unavailable. Check its address and network."
    TvErrorKind.TIMEOUT -> "Request timed out; it may already have executed."
    TvErrorKind.TLS -> "TV certificate changed or secure TLS is unavailable. Verify trust again."
    TvErrorKind.PROTOCOL -> "The TV returned an invalid or unsuccessful response."
    TvErrorKind.BUSY -> "Another TV request is in progress."
})

interface TvClient {
    /** TLS-only first-use probe, no HTTP, PIN, or AUTH. Does not enroll trust. SHA-256 lowercase hex. */
    suspend fun probeCertificate(endpoint: Endpoint): String
    /** fingerprint must come from explicit user acceptance for this exact Endpoint. */
    suspend fun startPairing(endpoint: Endpoint, fingerprint: String, deviceId: String, deviceName: String): PairingChallenge
    suspend fun finishPairing(endpoint: Endpoint, fingerprint: String, deviceId: String, challenge: PairingChallenge, pin: String): String
    suspend fun cancelPairing(endpoint: Endpoint, fingerprint: String, deviceId: String, challenge: PairingChallenge)
    suspend fun sendKey(endpoint: Endpoint, fingerprint: String, authToken: String, key: RemoteKey)
}
