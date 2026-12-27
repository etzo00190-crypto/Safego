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
        const val PRODUCT_ID = "safego_family_premium_monthly"
    }

    private val appContext = context.applicationContext
    private var productDetails: ProductDetails? = null

    private val billingClient = BillingClient.newBuilder(appContext)
        .setListener { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                purchases.forEach { handlePurchase(it) }
            } else if (result.responseCode != BillingClient.BillingResponseCode.USER_CANCELED) {
                onStatus("Google Play: ${result.debugMessage}")
            }
        }
        .enablePendingPurchases(
            com.android.billingclient.api.PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .build()
        )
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
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT_ID)
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()
        billingClient.queryProductDetailsAsync(params) { result, queryResult ->
            productDetails = queryResult.productDetailsList?.firstOrNull()
            if (result.responseCode == BillingClient.BillingResponseCode.OK && productDetails != null) {
                onReady(true)
            } else {
                onStatus("Das SAFEGO-Premium-Abo ist in Google Play noch nicht eingerichtet.")
                onReady(false)
            }
        }
    }

    fun launchPurchase(activity: Activity) {
        val details = productDetails
        if (!billingClient.isReady || details == null) {
            connect { ready ->
                if (ready) launchPurchase(activity)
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
        if (PRODUCT_ID in purchase.products) {
            onPurchaseForVerification(purchase.purchaseToken, PRODUCT_ID)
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
