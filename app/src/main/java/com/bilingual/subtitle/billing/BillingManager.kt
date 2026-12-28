package com.bilingual.subtitle.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.AcknowledgePurchaseParams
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
import com.bilingual.subtitle.BuildConfig
import com.bilingual.subtitle.config.AppConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BillingUiState(
    val isPro: Boolean = false,
    /** 由 Google Play 動態回傳的在地化價格（禁止寫死價格）；尚未連線或無 GMS 時為 null */
    val displayPrice: String? = null,
    val isStoreAvailable: Boolean = false,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val debugOverrideEnabled: Boolean = false
)

/**
 * Google Play Billing 管理器（一次性非消耗型 Non-Consumable Pro 買斷）：
 * - 自動查詢商品價格（displayPrice）與歷史已購權益
 * - 支援購買與「恢復購買」
 * - 在無 Google Play 服務的華為裝置上安全降級不閃退
 * - Debug 建置額外提供本機切換 Free / Pro 測試開關（Release 版自動移除）
 */
class BillingManager(context: Context) : PurchasesUpdatedListener {

    companion object {
        private const val TAG = "BillingManager"
        private const val PREFS_NAME = "billing_prefs"
        private const val KEY_CACHED_PRO = "cached_pro_unlocked"
        private const val KEY_DEBUG_PRO = "debug_pro_override"
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        BillingUiState(
            isPro = loadInitialProState(),
            debugOverrideEnabled = BuildConfig.DEBUG && prefs.getBoolean(KEY_DEBUG_PRO, false)
        )
    )
    val state: StateFlow<BillingUiState> = _state.asStateFlow()

    private var productDetails: ProductDetails? = null
    private var billingClient: BillingClient? = null

    init {
        initBillingClient()
    }

    private fun loadInitialProState(): Boolean {
        if (BuildConfig.DEBUG && prefs.getBoolean(KEY_DEBUG_PRO, false)) {
            return true
        }
        return prefs.getBoolean(KEY_CACHED_PRO, false)
    }

    private fun initBillingClient() {
        try {
            val client = BillingClient.newBuilder(appContext)
                .setListener(this)
                .enablePendingPurchases(
                    PendingPurchasesParams.newBuilder()
                        .enableOneTimeProducts()
                        .build()
                )
                .build()
            billingClient = client
            connectAndRefresh()
        } catch (e: Throwable) {
            Log.w(TAG, "Google Play Billing unavailable on this device", e)
            _state.update { it.copy(isStoreAvailable = false) }
        }
    }

    fun connectAndRefresh() {
        val client = billingClient ?: return
        if (client.isReady) {
            queryProductDetails()
            queryExistingPurchases(showRestoreFeedback = false)
            return
        }
        try {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        _state.update { it.copy(isStoreAvailable = true) }
                        queryProductDetails()
                        queryExistingPurchases(showRestoreFeedback = false)
                    } else {
                        Log.w(TAG, "Billing setup failed: ${result.responseCode} ${result.debugMessage}")
                        _state.update { it.copy(isStoreAvailable = false) }
                    }
                }

                override fun onBillingServiceDisconnected() {
                    _state.update { it.copy(isStoreAvailable = false) }
                }
            })
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to start billing connection", e)
            _state.update { it.copy(isStoreAvailable = false) }
        }
    }

    private fun queryProductDetails() {
        val client = billingClient ?: return
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(AppConfig.PRO_PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()

        client.queryProductDetailsAsync(params) { result, detailsList ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val found = detailsList.firstOrNull { it.productId == AppConfig.PRO_PRODUCT_ID }
                productDetails = found
                val formattedPrice = found?.oneTimePurchaseOfferDetails?.formattedPrice
                _state.update { it.copy(displayPrice = formattedPrice, isStoreAvailable = found != null) }
            }
        }
    }

    fun launchPurchase(activity: Activity) {
        val client = billingClient
        val details = productDetails
        if (client == null || !client.isReady || details == null) {
            _state.update {
                it.copy(statusMessage = "目前無法連線至 Google Play 商店，請確認網路與商店服務狀態。")
            }
            connectAndRefresh()
            return
        }

        _state.update { it.copy(isBusy = true, statusMessage = null) }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()

        val result = client.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _state.update {
                it.copy(
                    isBusy = false,
                    statusMessage = "無法啟動付款流程（代碼 ${result.responseCode}）"
                )
            }
        }
    }

    fun restorePurchases() {
        val client = billingClient
        if (client == null || !client.isReady) {
            _state.update { it.copy(statusMessage = "正在連線 Google Play 檢查購買紀錄…") }
            connectAndRefresh()
            return
        }
        _state.update { it.copy(isBusy = true, statusMessage = null) }
        queryExistingPurchases(showRestoreFeedback = true)
    }

    private fun queryExistingPurchases(showRestoreFeedback: Boolean) {
        val client = billingClient ?: return
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        client.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val proPurchase = purchases.firstOrNull { p ->
                    p.products.contains(AppConfig.PRO_PRODUCT_ID) &&
                        p.purchaseState == Purchase.PurchaseState.PURCHASED
                }
                if (proPurchase != null) {
                    acknowledgeIfNeeded(proPurchase)
                    grantProEntitlement(
                        message = if (showRestoreFeedback) "已成功恢復 Pro 授權！" else null
                    )
                } else {
                    prefs.edit().putBoolean(KEY_CACHED_PRO, false).apply()
                    val debugPro = BuildConfig.DEBUG && prefs.getBoolean(KEY_DEBUG_PRO, false)
                    _state.update {
                        it.copy(
                            isPro = debugPro,
                            isBusy = false,
                            statusMessage = if (showRestoreFeedback) "此帳號尚未查到 Pro 購買紀錄" else it.statusMessage
                        )
                    }
                }
            } else {
                _state.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = if (showRestoreFeedback) "恢復購買失敗（代碼 ${result.responseCode}）" else it.statusMessage
                    )
                }
            }
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val proPurchase = purchases?.firstOrNull {
                    it.products.contains(AppConfig.PRO_PRODUCT_ID) &&
                        it.purchaseState == Purchase.PurchaseState.PURCHASED
                }
                if (proPurchase != null) {
                    acknowledgeIfNeeded(proPurchase)
                    grantProEntitlement(message = "感謝支持！已解鎖 Pro 完整功能。")
                } else {
                    _state.update { it.copy(isBusy = false) }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _state.update { it.copy(isBusy = false, statusMessage = null) }
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                grantProEntitlement(message = "已偵測到先前的 Pro 購買紀錄，已自動恢復。")
            }
            else -> {
                _state.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "購買未完成（代碼 ${result.responseCode}）"
                    )
                }
            }
        }
    }

    private fun acknowledgeIfNeeded(purchase: Purchase) {
        if (purchase.isAcknowledged) return
        val client = billingClient ?: return
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        client.acknowledgePurchase(params) { result ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "Acknowledge failed: ${result.responseCode}")
            }
        }
    }

    private fun grantProEntitlement(message: String?) {
        prefs.edit().putBoolean(KEY_CACHED_PRO, true).apply()
        _state.update {
            it.copy(
                isPro = true,
                isBusy = false,
                statusMessage = message
            )
        }
    }

    /**
     * 僅限 Debug 建置使用的本機 Free / Pro 切換開關（Release 正式版無效）
     */
    fun setDebugProOverride(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        prefs.edit().putBoolean(KEY_DEBUG_PRO, enabled).apply()
        val effectivePro = enabled || prefs.getBoolean(KEY_CACHED_PRO, false)
        _state.update {
            it.copy(
                isPro = effectivePro,
                debugOverrideEnabled = enabled,
                statusMessage = if (enabled) "Debug：已切換為 Pro 模式" else "Debug：已切換為免費版模式"
            )
        }
    }

    fun clearStatusMessage() {
        _state.update { it.copy(statusMessage = null) }
    }

    fun release() {
        runCatching { billingClient?.endConnection() }
        billingClient = null
    }
}
