package com.familyarchive.tv.pairing

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.DEVICE_KIND_TV
import com.familyarchive.core.api.PairingCreateDto
import com.familyarchive.core.api.PairingPollDto
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.core.auth.normalizeServerUrl
import kotlinx.coroutines.delay
import retrofit2.HttpException
import java.time.OffsetDateTime

const val DEFAULT_MAX_CODES = 3

/** Device-code pairing against one server. Stateless: each [run] is one attempt. */
class PairingFlow(
    private val tokens: TokenStore,
    private val apiFor: (String) -> ArchiveApi,
    private val deviceName: String,
    private val maxCodes: Int = DEFAULT_MAX_CODES,
) {
    /**
     * Requests a code, polls until a family member confirms it, then stores the token, reports
     * [PairingState.Paired] and returns true. An expired code (410) is replaced automatically up to
     * [maxCodes] codes in total; after that reports [PairingState.CodeExpired] and returns false.
     * Network/server failures are thrown; cancel the coroutine to stop polling.
     */
    suspend fun run(serverUrl: String, onState: (PairingState) -> Unit): Boolean {
        val baseUrl = normalizeServerUrl(serverUrl)
        val api = apiFor(baseUrl)
        onState(PairingState.Requesting)
        var renewed = false
        repeat(maxCodes) {
            val pairing = api.createPairing(PairingCreateDto(deviceName, DEVICE_KIND_TV))
            onState(PairingState.ShowCode(pairing.code, OffsetDateTime.parse(pairing.expiresAt).toInstant(), renewed))
            poll@ while (true) {
                delay(pairing.pollInterval.coerceAtLeast(1) * 1000L)
                val response = api.pollPairing(pairing.pairingId, PairingPollDto(pairing.pollSecret))
                when (response.code()) {
                    200 -> {
                        val token = response.body()?.token ?: throw HttpException(response)
                        tokens.save(baseUrl, token)
                        onState(PairingState.Paired)
                        return true
                    }
                    202 -> continue@poll
                    410 -> break@poll
                    else -> throw HttpException(response)
                }
            }
            renewed = true
        }
        onState(PairingState.CodeExpired)
        return false
    }
}
