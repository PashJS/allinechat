package com.alline.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * Live Alline Plus entitlement, mirrored from the server. The server is the
 * ONLY authority: this is seeded from GET /billing/v1/subscription and kept
 * fresh by the 'plus:status' socket event (pushed to every device the moment
 * a purchase / renewal / cancellation / refund is verified anywhere).
 */
object PlusState {
    var active by mutableStateOf(false)
        private set
    var status by mutableStateOf<NetworkModule.PlusStatus?>(null)
        private set

    fun apply(s: NetworkModule.PlusStatus?) {
        status = s
        active = s?.plus == true
    }

    /** Parse the 'plus:status' socket payload (org.json, null-safe). */
    fun applyJson(o: org.json.JSONObject) {
        fun str(k: String): String? = if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() }
        apply(
            NetworkModule.PlusStatus(
                plus = o.optBoolean("plus", false),
                tier = str("tier"),
                state = str("state") ?: "none",
                provider = str("provider"),
                until = o.optLong("until", 0L),
                willRenew = o.optBoolean("willRenew", false),
                platform = str("platform"),
                plan = str("plan"),
                interval = str("interval"),
                includedWith = str("includedWith")
            )
        )
    }

    suspend fun refresh() {
        NetworkModule.getPlusStatus()?.let { apply(it) }
    }
}

/**
 * Google Play Billing integration for the Alline Plus subscription, with a
 * Paddle-checkout browser fallback for direct-APK installs (Alline also ships
 * outside the Play Store — Play Billing only works for Play-distributed
 * builds, so both paths are first-class):
 *
 *   subscribe() → Play sheet (product `alline_plus_monthly`) → purchase token
 *                 → POST /billing/v1/google/verify (server verifies with the
 *                 Play Developer API AND acknowledges) → Plus active
 *   fallback    → POST /billing/v1/paddle/checkout → browser → server webhook
 *                 → 'plus:status' socket push / status polling → Plus active
 *
 * The client never flips entitlement on its own — every path ends with the
 * backend's verified status.
 */
object PlusBilling {
    const val PRODUCT_ID = "alline_plus_monthly"

    sealed interface Outcome {
        /** Backend verified the purchase — Plus is active. */
        data object Success : Outcome
        /** Play says the payment is still processing (e.g. pending cash payment). */
        data object Pending : Outcome
        /** User dismissed the Play sheet. */
        data object Cancelled : Outcome
        /** Paddle checkout opened in the browser — poll for completion. */
        data object BrowserOpened : Outcome
        /** No provider is configured server-side yet. */
        data object NotConfigured : Outcome
        data class Error(val code: String) : Outcome
        /** Internal: Play unavailable on this install → caller falls back. */
        data object PlayUnavailable : Outcome
    }

    /** Matches the server's accountTag(): sha256("alline:"+usernameLc) hex —
     *  sent as obfuscatedAccountId so a purchase is provably tied to the
     *  signed-in Alline account (wrong-account detection, 64 chars exactly). */
    fun accountTag(username: String): String {
        val d = MessageDigest.getInstance("SHA-256")
            .digest("alline:${username.trim().lowercase()}".toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private var client: BillingClient? = null
    /** Await-point for the in-flight billing flow; completed by the listener. */
    @Volatile private var pendingResult: CompletableDeferred<Outcome>? = null

    private val listener = PurchasesUpdatedListener { result, purchases ->
        val waiter = pendingResult
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val purchase = purchases?.firstOrNull { it.products.contains(PRODUCT_ID) }
                if (purchase == null) {
                    waiter?.complete(Outcome.Error("no_purchase")); pendingResult = null
                } else {
                    // Verification is a network call — never on the main thread.
                    CoroutineScope(Dispatchers.IO).launch {
                        val out = handlePurchase(purchase)
                        waiter?.complete(out)
                        pendingResult = null
                    }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                waiter?.complete(Outcome.Cancelled); pendingResult = null
            }
            else -> {
                waiter?.complete(Outcome.Error("play_${result.responseCode}")); pendingResult = null
            }
        }
    }

    /** Send the token to the backend; the server verifies against the Play
     *  Developer API, grants Plus, and acknowledges the purchase. */
    private suspend fun handlePurchase(purchase: Purchase): Outcome {
        return when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                val (status, err) = NetworkModule.verifyGooglePurchase(purchase.purchaseToken, PRODUCT_ID)
                if (status?.plus == true) { PlusState.apply(status); Outcome.Success }
                else Outcome.Error(err ?: "verify_failed")
            }
            Purchase.PurchaseState.PENDING -> Outcome.Pending
            else -> Outcome.Error("state_${purchase.purchaseState}")
        }
    }

    private suspend fun connect(context: Context): BillingClient? {
        client?.let { if (it.isReady) return it }
        val c = BillingClient.newBuilder(context.applicationContext)
            .setListener(listener)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build()
        val ok = suspendCancellableCoroutine { cont ->
            c.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(r: BillingResult) {
                    if (cont.isActive) cont.resume(r.responseCode == BillingClient.BillingResponseCode.OK)
                }
                override fun onBillingServiceDisconnected() {
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
        return if (ok) { client = c; c } else { runCatching { c.endConnection() }; null }
    }

    private suspend fun queryPlusProduct(c: BillingClient): ProductDetails? {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()
        val res = c.queryProductDetails(params)
        if (res.billingResult.responseCode != BillingClient.BillingResponseCode.OK) return null
        return res.productDetailsList?.firstOrNull()
    }

    /** Full subscribe flow: Play first, Paddle-in-browser as fallback. */
    suspend fun subscribe(activity: Activity, username: String, plan: String = "1tb", interval: String = "month"): Outcome {
        // The Play product is the monthly 1 TB plan; every other plan and the
        // yearly options are sold through Paddle.
        val play = if (plan == "1tb" && interval == "month") tryPlaySubscribe(activity, username) else Outcome.PlayUnavailable
        if (play != Outcome.PlayUnavailable) return play

        // Not a Play-distributed install (or Play has no product) → Paddle
        // checkout in the browser. Completion arrives via webhook → socket.
        val (url, err) = NetworkModule.startPaddleCheckout(plan, interval)
        if (url != null) { openUrl(activity, url); return Outcome.BrowserOpened }
        return if (err == "billing_unavailable") Outcome.NotConfigured
        else Outcome.Error(err ?: "unknown")
    }

    private suspend fun tryPlaySubscribe(activity: Activity, username: String): Outcome {
        val c = connect(activity) ?: return Outcome.PlayUnavailable
        val pd = queryPlusProduct(c) ?: return Outcome.PlayUnavailable
        val offerToken = pd.subscriptionOfferDetails?.firstOrNull()?.offerToken
            ?: return Outcome.PlayUnavailable
        pendingResult?.complete(Outcome.Cancelled)
        val waiter = CompletableDeferred<Outcome>()
        pendingResult = waiter
        val flow = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(pd)
                        .setOfferToken(offerToken)
                        .build()
                )
            )
            .setObfuscatedAccountId(accountTag(username))
            .build()
        val launch = c.launchBillingFlow(activity, flow)
        if (launch.responseCode != BillingClient.BillingResponseCode.OK) {
            pendingResult = null
            return Outcome.PlayUnavailable
        }
        return waiter.await()
    }

    /**
     * Restore purchases: re-send any owned Play subscription to the backend,
     * then fall through to a provider-agnostic server re-sync (covers Paddle
     * and account switching — the server rejects tokens bound to another
     * Alline account with `wrong_account`).
     */
    suspend fun restore(context: Context): NetworkModule.PlusStatus? {
        var status: NetworkModule.PlusStatus? = null
        val c = connect(context)
        if (c != null) {
            val res = c.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
            )
            if (res.billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                for (p in res.purchasesList) {
                    if (!p.products.contains(PRODUCT_ID)) continue
                    if (p.purchaseState != Purchase.PurchaseState.PURCHASED) continue
                    status = NetworkModule.restorePlus(p.purchaseToken, PRODUCT_ID) ?: status
                }
            }
        }
        if (status?.plus != true) status = NetworkModule.restorePlus() ?: status
        status?.let { PlusState.apply(it) }
        return status
    }

    fun openUrl(context: Context, url: String) {
        runCatching {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (context !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
    }

    /** Play's own manage-subscription page for this product. */
    fun playManageUrl(): String =
        "https://play.google.com/store/account/subscriptions?sku=$PRODUCT_ID&package=com.alline.chat"
}
