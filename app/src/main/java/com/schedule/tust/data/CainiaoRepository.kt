package com.schedule.tust.data

import android.content.Context
import com.schedule.tust.cainiao.core.model.Credential
import com.schedule.tust.cainiao.core.model.ExpressItem
import com.schedule.tust.cainiao.core.model.IdentityCode
import com.schedule.tust.cainiao.core.model.PickupCode
import com.schedule.tust.cainiao.core.model.Platform
import com.schedule.tust.cainiao.core.storage.CredentialStore
import com.schedule.tust.cainiao.core.storage.SavedCredential
import com.schedule.tust.cainiao.platform.taobao.TaobaoAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CainiaoRepository(context: Context) {
    private val store = CredentialStore(context.applicationContext)
    private val adapter = TaobaoAdapter()
    var pendingRiskUrl: String? = null
        private set

    val credential: Credential?
        get() = store.load(Platform.TAOBAO.name)?.let {
            Credential(Platform.TAOBAO, it.token, it.extra, it.capturedAt)
        }

    val mobile: String get() = credential?.extra?.get("mobile").orEmpty()

    fun adapterLoginCookies(): String = adapter.loginCookieHeader

    suspend fun sendCode(phone: String) = withContext(Dispatchers.IO) {
        check(phone.matches(Regex("1\\d{10}"))) { "请输入正确的 11 位手机号" }
        adapter.sendSmsCode(phone)
    }

    suspend fun login(phone: String, code: String): Credential = withContext(Dispatchers.IO) {
        check(code.matches(Regex("\\d{4,6}"))) { "请输入短信验证码" }
        when (val result = adapter.smsLogin(phone, code)) {
            is TaobaoAdapter.SmsLoginResult.Done -> result.cred.also { save(it) }
            is TaobaoAdapter.SmsLoginResult.NeedSelect -> error("该手机号绑定了多个淘宝账号，请改用常用账号登录")
            is TaobaoAdapter.SmsLoginResult.RiskCheck -> {
                pendingRiskUrl = result.url
                error("淘宝要求额外身份验证，请完成后点击“我已完成验证”")
            }
        }
    }

    suspend fun finishRiskCheck(cookieHeader: String): Credential = withContext(Dispatchers.IO) {
        adapter.completeRiskCheck(cookieHeader).also { save(it) }
    }

    private fun save(cred: Credential) {
        store.save(SavedCredential(cred.platform.name, cred.token, cred.extra, cred.capturedAt))
    }

    suspend fun logout() = withContext(Dispatchers.IO) { store.clear(Platform.TAOBAO.name) }

    suspend fun identity(): IdentityCode = withContext(Dispatchers.IO) {
        val cred = credential ?: error("请先登录淘宝账号")
        adapter.fetchIdentityCode(cred)
    }

    suspend fun packages(page: Int = 1): List<ExpressItem> = withContext(Dispatchers.IO) {
        val cred = credential ?: error("请先登录淘宝账号")
        adapter.fetchExpressList(cred, page)
    }

    suspend fun pickupCode(expressId: String): PickupCode? = withContext(Dispatchers.IO) {
        val cred = credential ?: error("请先登录淘宝账号")
        adapter.fetchPickupCode(cred, expressId)
    }
}
