package com.schedule.tust.data.ujing

import android.content.Context
import com.schedule.tust.data.Crypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class UJingAccount(val mobile: String, val nickname: String, val subjectId: Int)
data class UJingStore(val id: String, val name: String, val address: String)
data class UJingOrder(val id: String, val title: String, val status: String)

class UJingRepository(context: Context) {
    private val prefs = context.getSharedPreferences("ujing_secure", Context.MODE_PRIVATE)
    private val api = UJingApi()

    val account: UJingAccount?
        get() = runCatching {
            val token = prefs.getString("token", "")?.takeIf { it.isNotBlank() } ?: return null
            Crypto.decryptOrNull(token) ?: return null
            UJingAccount(prefs.getString("mobile", "").orEmpty(), prefs.getString("nickname", "").orEmpty(), prefs.getInt("subject", 0))
        }.getOrNull()

    private fun token(): String = account?.let { prefs.getString("token", null) }?.let { Crypto.decryptOrNull(it) }.orEmpty()

    suspend fun sendCode(mobile: String, voice: Boolean = false): String = withContext(Dispatchers.IO) {
        check(mobile.matches(Regex("1\\d{10}"))) { "请输入正确的 11 位手机号" }
        val r = api.sendCaptcha(mobile, voice)
        if (!r.ok) error(r.message.ifBlank { "验证码发送失败" })
        r.message.ifBlank { "验证码已发送" }
    }

    suspend fun login(mobile: String, code: String): UJingAccount = withContext(Dispatchers.IO) {
        check(mobile.matches(Regex("1\\d{10}"))) { "请输入正确的 11 位手机号" }
        check(code.matches(Regex("\\d{4,6}"))) { "请输入短信验证码" }
        val r = api.login(mobile, code)
        if (!r.ok) error(r.message.ifBlank { "登录失败" })
        val data = r.obj ?: error("登录响应缺少账号信息")
        check(data.optString("token").isNotBlank()) { "登录响应缺少 token" }
        val subject = data.optInt("serviceSubjectId", data.optInt("subjectId", 0))
        val item = UJingAccount(mobile, data.optString("nickName", data.optString("nickname", "")), subject)
        prefs.edit()
            .putString("token", Crypto.encrypt(data.optString("token")))
            .putString("mobile", item.mobile)
            .putString("nickname", item.nickname)
            .putInt("subject", item.subjectId)
            .apply()
        item
    }

    suspend fun logout() = withContext(Dispatchers.IO) { prefs.edit().clear().apply() }

    suspend fun balance(): String = withContext(Dispatchers.IO) {
        val acc = account ?: error("请先登录 U净")
        check(acc.subjectId > 0) { "账号未绑定服务主体，请打开官方 U净选择校区后再试" }
        val r = api.balance(token(), acc.subjectId)
        if (!r.ok) error(r.message.ifBlank { "余额查询失败" })
        formatMoney(r.obj?.opt("balance") ?: r.obj?.opt("amount"))
    }

    suspend fun runningOrders(): List<UJingOrder> = withContext(Dispatchers.IO) {
        val r = api.washerRunning(token())
        if (!r.ok) error(r.message.ifBlank { "订单查询失败" })
        val o = r.obj ?: return@withContext emptyList()
        val arr = o.optJSONArray("list") ?: o.optJSONArray("orders") ?: JSONArray()
        (0 until arr.length()).map { i ->
            val item = arr.optJSONObject(i) ?: JSONObject()
            UJingOrder(item.optString("orderId", item.optString("id")), item.optString("storeName", "洗衣订单"), item.optString("orderStatus", item.optString("status", "")))
        }
    }

    suspend fun waterOrders(): List<UJingOrder> = withContext(Dispatchers.IO) {
        val r = api.waterOrderList(token())
        if (!r.ok) error(r.message.ifBlank { "饮水订单查询失败" })
        val arr = r.arr ?: JSONArray()
        (0 until arr.length()).map { i ->
            val item = arr.optJSONObject(i) ?: JSONObject()
            UJingOrder(item.optString("orderId", item.optString("id")), "饮水订单", item.optString("orderStatus", item.optString("status", "")))
        }
    }

    suspend fun startWater(deviceCode: String): String = withContext(Dispatchers.IO) {
        val acc = account ?: error("请先登录 U净")
        val r = api.waterChangeSubject(token(), deviceCode, "7")
        if (!r.ok) error(r.message.ifBlank { "设备识别失败，请确认二维码属于饮水机" })
        val data = r.obj ?: error("设备响应异常")
        val subject = data.optString("newServiceSubjectId", data.optString("serviceSubjectId"))
        if (subject.isBlank()) error("设备未返回服务主体")
        prefs.edit().putInt("subject", subject.toIntOrNull() ?: acc.subjectId).apply()
        val created = api.waterCreateOrder(token(), deviceCode, "7", subject)
        if (!created.ok) error(created.message.ifBlank { "取水订单创建失败" })
        val order = created.obj?.optString("orderId", created.obj?.optString("id").orEmpty()).orEmpty()
        if (order.isBlank()) "取水请求已提交，请查看设备状态" else "取水订单已创建：$order"
    }

    private fun formatMoney(value: Any?): String = when (value) {
        null, "" -> "—"
        is Number -> "¥%.2f".format(value.toDouble() / 100.0)
        else -> value.toString()
    }
}
