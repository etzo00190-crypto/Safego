package de.safego.app

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Client-side Google Play Billing bridge.
 *
 * A purchase is NOT considered premium until the trusted Supabase
 * verification endpoint validates its purchase token with Google Play.
 */
class SafeGoBilling(
    context: Context,
    private val onPurchaseForVerification: (purchaseToken: String, productId: String) -> Unit,
    private val onStatus: (String) -> Unit
) {
    companion object {
        const val MONTHLY_PRODUCT_ID = "safego_family_premium_monthly"
        const val YEARLY_PRODUCT_ID = "safego_family_premium_yearly"
        val PRODUCT_IDS = listOf(MONTHLY_PRODUCT_ID, YEARLY_PRODUCT_ID)
    }

    private val appContext = context.applicationContext
    private val productDetails = mutableMapOf<String, ProductDetails>()

    fun isProductAvailable(productId: String): Boolean = productDetails.containsKey(productId)

    private val billingClient = BillingClient.newBuilder(appContext)
        .setListener { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                purchases.forEach { handlePurchase(it) }
            } else if (result.responseCode != BillingClient.BillingResponseCode.USER_CANCELED) {
                onStatus("Google Play: ${result.debugMessage}")
            }
        }
        .enablePendingPurchases()
        .build()

    fun connect(onReady: (Boolean) -> Unit = {}) {
        if (billingClient.isReady) {
            queryProduct(onReady)
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryProduct(onReady)
                } else {
                    onStatus("Google Play Billing ist noch nicht verfügbar: ${result.debugMessage}")
                    onReady(false)
                }
            }

            override fun onBillingServiceDisconnected() {
                onStatus("Verbindung zu Google Play wurde unterbrochen.")
            }
        })
    }

    private fun queryProduct(onReady: (Boolean) -> Unit) {
        val products = PRODUCT_IDS.map { productId ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(productId)
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(products)
            .build()
        billingClient.queryProductDetailsAsync(params) { result, queryResult ->
            productDetails.clear()
            queryResult.forEach { details -> productDetails[details.productId] = details }
            if (result.responseCode == BillingClient.BillingResponseCode.OK && productDetails.isNotEmpty()) {
                onReady(true)
            } else {
                onStatus("SAFEGO-Premium-Abos sind in Google Play noch nicht eingerichtet.")
                onReady(false)
            }
        }
    }

    fun launchPurchase(activity: Activity, obfuscatedAccountId: String, productId: String) {
        if (productId !in PRODUCT_IDS) {
            onStatus("Unbekanntes SAFEGO-Premiumprodukt.")
            return
        }
        val details = productDetails[productId]
        if (!billingClient.isReady || details == null) {
            connect { ready ->
                if (ready && isProductAvailable(productId)) launchPurchase(activity, obfuscatedAccountId, productId)
                else if (ready) onStatus("Dieses SAFEGO-Abo ist in Google Play noch nicht eingerichtet.")
            }
            return
        }
        val offerToken = details.subscriptionOfferDetails?.firstOrNull()?.offerToken
        if (offerToken.isNullOrBlank()) {
            onStatus("Für das Premium-Abo ist noch kein Google-Play-Angebot hinterlegt.")
            return
        }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(offerToken)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setObfuscatedAccountId(obfuscatedAccountId)
            .setProductDetailsParamsList(listOf(productParams))
            .build()
        val result = billingClient.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            onStatus("Kauf konnte nicht gestartet werden: ${result.debugMessage}")
        }
    }

    fun queryExistingPurchases() {
        if (!billingClient.isReady) {
            connect { ready -> if (ready) queryExistingPurchases() }
            return
        }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        billingClient.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                purchases.forEach { handlePurchase(it) }
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) {
            if (purchase.purchaseState == Purchase.PurchaseState.PENDING) {
                onStatus("Google Play-Zahlung steht noch aus. Premium ist noch nicht aktiv.")
            }
            return
        }
        purchase.products.firstOrNull { it in PRODUCT_IDS }?.let { productId ->
            onPurchaseForVerification(purchase.purchaseToken, productId)
        }
    }

    fun acknowledgeVerifiedPurchase(purchaseToken: String, onComplete: (Boolean) -> Unit = {}) {
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchaseToken)
            .build()
        billingClient.acknowledgePurchase(params) { result ->
            onComplete(result.responseCode == BillingClient.BillingResponseCode.OK)
        }
    }

    fun close() {
        if (billingClient.isReady) billingClient.endConnection()
    }
}
