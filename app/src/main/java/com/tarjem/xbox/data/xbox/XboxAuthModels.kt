package com.tarjem.xbox.data.xbox

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Complete authenticated session bundle stored securely on device.
 */
@Serializable
data class XboxTokens(
    val msaAccessToken: String = "",
    val msaRefreshToken: String = "",
    val msaExpiresAtEpochSec: Long = 0L,
    val userToken: String = "",
    val userHash: String = "",
    val xstsGssvToken: String = "",
    val gsToken: String = "",
    val gsTokenExpiresAtEpochSec: Long = 0L,
    val baseUri: String = DEFAULT_XHOME_BASE_URI,
    val gamertag: String = ""
) {
    val isSignedIn: Boolean
        get() = gsToken.isNotBlank() && msaRefreshToken.isNotBlank()

    val isGsTokenFresh: Boolean
        get() = gsToken.isNotBlank() && (System.currentTimeMillis() / 1000L) < (gsTokenExpiresAtEpochSec - 120L)

    companion object {
        const val DEFAULT_XHOME_BASE_URI = "https://xhome.gssv-play-prod.xboxlive.com"
    }
}

/**
 * Represents a physical Xbox Series X|S or Xbox One console linked to the user account.
 */
@Serializable
data class XboxConsole(
    val serverId: String,
    val deviceName: String,
    val consoleType: String = "Xbox",
    val powerState: String = "Unknown",
    val outOfHomeWarning: Boolean = false,
    val wirelessWarning: Boolean = false
) {
    val isPoweredOn: Boolean
        get() = powerState.equals("On", ignoreCase = true)

    val isConnectedStandby: Boolean
        get() = powerState.equals("ConnectedStandby", ignoreCase = true)
}

@Serializable
data class XHomeSessionResponse(
    val sessionId: String = "",
    val sessionPath: String = ""
)

@Serializable
data class XHomeSessionState(
    val state: String = "",
    val errorDetails: ErrorDetails? = null
) {
    @Serializable
    data class ErrorDetails(
        val code: String? = null,
        val message: String? = null
    )
}

@Serializable
data class ExchangeEnvelope(
    val exchangeResponse: String? = null,
    val status: String? = null
)

@Serializable
data class RemoteSdpPayload(
    val sdp: String = "",
    val sdpType: String = "answer"
)

@Serializable
data class RemoteIceCandidatePayload(
    val candidate: String = "",
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null
)

@Serializable
data class ServersHomeResponse(
    val results: List<ServerResult> = emptyList()
) {
    @Serializable
    data class ServerResult(
        val serverId: String = "",
        val deviceName: String = "",
        val consoleType: String = "Xbox",
        val powerState: String = "Unknown",
        val outOfHomeWarning: Boolean = false,
        val wirelessWarning: Boolean = false
    )
}

@Serializable
data class DeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String = "",
    @SerialName("user_code") val userCode: String = "",
    @SerialName("verification_uri") val verificationUri: String = "https://www.microsoft.com/link",
    @SerialName("expires_in") val expiresIn: Int = 900,
    val interval: Int = 5
)

sealed interface StreamConnectionState {
    data object Idle : StreamConnectionState
    data class Connecting(val stepArabic: String) : StreamConnectionState
    data class Connected(val consoleName: String, val sessionId: String) : StreamConnectionState
    data class Error(val messageArabic: String) : StreamConnectionState
}
