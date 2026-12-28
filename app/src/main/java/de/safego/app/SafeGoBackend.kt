package de.safego.app

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * SAFEGO Supabase REST client.
 * The publishable key is intended for client apps; never put a service-role key here.
 */
object SafeGoBackend {
    const val BASE_URL = "https://vrhcimoskcboptsuuwhl.supabase.co"
    const val PUBLISHABLE_KEY = "sb_publishable_PyDY0ccgzci1TCrGEChuZw_tNTVdDv9"

    data class AuthResult(val accessToken: String, val refreshToken: String, val userId: String)

    class SupabaseHttpException(val statusCode: Int, message: String) : IllegalStateException(message)

    /**
     * Runs one authenticated request, refreshes only on HTTP 401, and retries once.
     * Rotated tokens are persisted through the encrypted token store.
     */
    fun <T> withFreshSession(context: Context, accessToken: String, action: (String) -> T): T {
        try {
            return action(accessToken)
        } catch (error: SupabaseHttpException) {
            if (error.statusCode != 401) throw error
            val refreshToken = SafeGoTokenStore.get(context, "supabase_refresh_token")
                ?: throw IllegalStateException("Deine Sitzung ist abgelaufen. Bitte melde dich erneut an.")
            val expectedUserId = context.getSharedPreferences("safego_settings", Context.MODE_PRIVATE)
                .getString("supabase_user_id", "").orEmpty()
            val session = try {
                refreshSession(refreshToken)
            } catch (refreshError: Exception) {
                throw IllegalStateException("Deine Sitzung konnte nicht erneuert werden. Bitte melde dich erneut an.", refreshError)
            }
            if (session.userId.isBlank() || (expectedUserId.isNotBlank() && session.userId != expectedUserId)) {
                throw IllegalStateException("Die erneuerte Sitzung konnte deinem SAFEGO-Konto nicht sicher zugeordnet werden. Bitte melde dich erneut an.")
            }
            SafeGoTokenStore.put(context, "supabase_access_token", session.accessToken)
            SafeGoTokenStore.put(context, "supabase_refresh_token", session.refreshToken)
            return action(session.accessToken)
        }
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        accessToken: String? = null
    ): JSONObject {
        val connection = (URL("$BASE_URL$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Accept", "application/json")
            if (accessToken != null) setRequestProperty("Authorization", "Bearer $accessToken")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (connection.responseCode !in 200..299) {
                val message = try {
                    JSONObject(response).optString("msg").ifBlank {
                        JSONObject(response).optString("message").ifBlank { response }
                    }
                } catch (_: Exception) { response }
                throw SupabaseHttpException(connection.responseCode, message.ifBlank { "Supabase-Fehler ${connection.responseCode}" })
            }
            if (response.isBlank()) return JSONObject()
            return when (val parsed = JSONTokener(response).nextValue()) {
                is JSONObject -> parsed
                is JSONArray -> JSONObject().put("raw", parsed)
                else -> JSONObject().put("value", parsed)
            }
        } finally {
            connection.disconnect()
        }
    }

    fun signUp(email: String, password: String): JSONObject {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        return request("POST", "/auth/v1/signup", body)
    }

    fun signIn(email: String, password: String): AuthResult {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        val result = request("POST", "/auth/v1/token?grant_type=password", body)
        val user = result.optJSONObject("user") ?: throw IllegalStateException("Anmeldedaten konnten nicht gelesen werden.")
        return AuthResult(
            result.getString("access_token"),
            result.optString("refresh_token"),
            user.getString("id")
        )
    }

    fun refreshSession(refreshToken: String): AuthResult {
        val body = JSONObject().put("refresh_token", refreshToken)
        val result = request("POST", "/auth/v1/token?grant_type=refresh_token", body)
        val user = result.optJSONObject("user")
        return AuthResult(
            result.getString("access_token"),
            result.optString("refresh_token").ifBlank { refreshToken },
            user?.optString("id").orEmpty()
        )
    }

    fun createPairingCode(token: String): String {
        val result = request("POST", "/rest/v1/rpc/safego_create_pairing_code", JSONObject(), token)
        return result.optString("value").ifBlank { result.toString().trim('"') }
    }

    fun redeemPairingCode(token: String, code: String): Boolean {
        val result = request(
            "POST",
            "/rest/v1/rpc/safego_redeem_pairing_code",
            JSONObject().put("p_code", code.trim()),
            token
        )
        return result.optBoolean("value", result.toString() == "true")
    }

    fun updateLocation(token: String, latitude: Double, longitude: Double, accuracy: Float): Boolean {
        val result = request(
            "POST",
            "/rest/v1/rpc/safego_update_location",
            JSONObject()
                .put("p_latitude", latitude)
                .put("p_longitude", longitude)
                .put("p_accuracy", accuracy.toDouble()),
            token
        )
        return result.optBoolean("value", result.toString() == "true")
    }

    fun setSharing(token: String, enabled: Boolean): Boolean {
        val result = request(
            "POST",
            "/rest/v1/rpc/safego_set_sharing",
            JSONObject().put("p_enabled", enabled),
            token
        )
        return result.optBoolean("value", result.toString() == "true")
    }

    fun stopSharing(token: String) {
        request("POST", "/rest/v1/rpc/safego_stop_sharing", JSONObject(), token)
    }

    fun unlinkFamily(token: String): Boolean {
        val result = request("POST", "/rest/v1/rpc/safego_unlink_family", JSONObject(), token)
        return result.optBoolean("value", result.toString() == "true")
    }

    fun deleteMyAccount(token: String) {
        require(token.isNotBlank()) { "Bitte zuerst anmelden." }
        request("POST", "/rest/v1/rpc/safego_delete_my_account", JSONObject(), token)
    }

    fun getMyFamily(token: String): JSONArray {
        val result = request("POST", "/rest/v1/rpc/safego_get_my_family", JSONObject(), token)
        return result.optJSONArray("raw") ?: JSONArray()
    }

    fun getFamilyLocations(token: String): String {
        // Use a SECURITY DEFINER RPC so parent-side reads are checked against the
        // authenticated family link instead of depending on direct table RLS access.
        val result = request("POST", "/rest/v1/rpc/safego_get_family_locations", JSONObject(), token)
        return JSONObject().put("raw", result.optJSONArray("raw") ?: JSONArray()).toString()
    }

    fun getMyEntitlement(token: String): JSONObject {
        val result = request("POST", "/rest/v1/rpc/safego_get_my_entitlement", JSONObject(), token)
        val rows = result.optJSONArray("raw")
        return if (rows != null && rows.length() > 0) rows.getJSONObject(0) else JSONObject()
    }

    fun verifyGooglePlayPurchase(
        token: String,
        purchaseToken: String,
        productId: String
    ): JSONObject {
        require(token.isNotBlank()) { "Bitte zuerst mit deinem SAFEGO-Konto anmelden." }
        require(purchaseToken.isNotBlank()) { "Google-Play-Kauftoken fehlt." }
        require(productId == "safego_family_premium_monthly" || productId == "safego_family_premium_yearly") { "Unbekanntes Premiumprodukt." }
        return request(
            "POST",
            "/functions/v1/verify-google-play",
            JSONObject()
                .put("purchaseToken", purchaseToken)
                .put("productId", productId),
            token
        )
    }
}
