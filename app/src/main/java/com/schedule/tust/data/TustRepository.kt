package com.schedule.tust.data

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.core.content.edit

class TustMfaRequiredException(message: String) : Exception(message)

/** 天科大统一身份认证 + 金智 URP 数据仓库。 */
class TustRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("tust_session", Context.MODE_PRIVATE)
    private val lock = Any()

    init {
        synchronized(lock) {
            ensurePython()
            call("configure", java.io.File(appContext.filesDir, "cas_session").absolutePath)
        }
    }

    val account: String
        get() = prefs.getString("account", "").orEmpty()

    private fun ensurePython() {
        if (Python.isStarted()) return
        synchronized(lock) {
            if (!Python.isStarted()) Python.start(AndroidPlatform(appContext))
        }
    }

    private fun module() = Python.getInstance().getModule("tust_bridge")

    private fun call(name: String, vararg args: Any): String =
        module().callAttr(name, *args).toString()

    private fun objectCall(name: String, vararg args: Any): JSONObject =
        JSONObject(call(name, *args))

    suspend fun restoreSession(): Boolean = withContext(Dispatchers.IO) {
        // 启动时只检查本地登录标记，不访问教务系统；是否仍需 VPN 由用户进入教务页时判断。
        account.isNotBlank() && java.io.File(appContext.filesDir, "cas_session").exists()
    }

    suspend fun login(account: String, password: String): TustLoginResult = withContext(Dispatchers.IO) {
        val r = objectCall("login", account, password)
        when (r.optString("status")) {
            "success", "already_logged_in" -> {
                prefs.edit { putString("account", account) }
                TustLoginResult.Success
            }
            "need_mfa" -> {
                prefs.edit { putString("account", r.optString("user_id", account).ifBlank { account }) }
                TustLoginResult.NeedMfa(
                    typeName = r.optString("type_name", "短信验证码"),
                    userId = r.optString("user_id", account),
                )
            }
            "need_captcha" -> TustLoginResult.NeedCaptcha(
                r.optString("message", "需要完成滑动验证码，请稍后重试")
            )
            else -> TustLoginResult.Failure(
                r.optString("message", "登录失败"),
                r.optString("status", "unknown"),
            )
        }
    }

    suspend fun completeBrowserLogin(account: String, cookies: Map<String, String>): Boolean = withContext(Dispatchers.IO) {
        check(cookies.keys.any { it.equals("CASTGC", true) }) { "浏览器登录尚未完成，请先完成统一身份认证" }
        val dir = java.io.File(appContext.filesDir, "cas_session").apply { mkdirs() }
        val target = java.io.File(dir, "cas_cookies.lwp")
        val temp = java.io.File(dir, "cas_cookies.lwp.tmp")
        val lines = cookies.map { (key, value) ->
            val domain = if (key.contains("@jw:")) ".jwxtxs.tust.edu.cn" else ".id.tust.edu.cn"
            val name = key.substringAfter("@jw:").substringBefore("=")
            "#HttpOnly_$domain\tTRUE\t/\tTRUE\t0\t$name\t$value"
        }
        temp.writeText("# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n")
        if (!temp.renameTo(target)) target.writeText(temp.readText())
        objectCall("reload_cookies")
        prefs.edit { putString("account", account) }
        true
    }

    suspend fun sendMfaCode(): JSONObject = withContext(Dispatchers.IO) {
        objectCall("mfa_send_code", "sms")
    }

    suspend fun submitMfaCode(code: String): JSONObject = withContext(Dispatchers.IO) {
        val r = objectCall("mfa_submit", code, false)
        if (r.optBoolean("ok")) prefs.edit {
            putString("account", r.optString("user_id", account).ifBlank { account })
        }
        r
    }

    suspend fun loadSchedule(): Result<List<TustCourse>> = withContext(Dispatchers.IO) {
        runCatching {
            val r = objectCall("fetch_schedule")
            if (!r.optBoolean("ok")) {
                if (r.optString("status") == "need_mfa") throw TustMfaRequiredException(r.optString("message"))
                error(r.optString("message", "课表加载失败"))
            }
            val arr = r.getJSONArray("courses")
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val weeks = o.optJSONArray("weeks") ?: JSONArray()
                    add(
                        TustCourse(
                            name = o.optString("course"),
                            teacher = o.optString("teacher"),
                            place = o.optString("place"),
                            campus = o.optString("campus"),
                            weekDay = o.optInt("week_day"),
                            startSection = o.optInt("start_section"),
                            endSection = o.optInt("end_section"),
                            weeks = buildList { for (j in 0 until weeks.length()) add(weeks.getInt(j)) },
                            weeksText = o.optString("weeks_text"),
                            code = o.optString("code"),
                        )
                    )
                }
            }
        }.onFailure { android.util.Log.e("TustRepository", "loadSchedule failed", it) }
    }

    suspend fun loadScores(): Result<List<TustScore>> = withContext(Dispatchers.IO) {
        runCatching {
            val r = objectCall("fetch_scores")
            if (!r.optBoolean("ok")) {
                if (r.optString("status") == "need_mfa") throw TustMfaRequiredException(r.optString("message"))
                error(r.optString("message", "成绩加载失败"))
            }
            val arr = r.getJSONArray("items")
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TustScore(
                            course = o.optString("course"),
                            score = o.optString("score"),
                            credit = o.optString("credit"),
                            gpa = o.optString("gpa"),
                            nature = o.optString("nature"),
                            teacher = o.optString("teacher"),
                            term = o.optString("term"),
                            code = o.optString("code"),
                            status = o.optString("status"),
                            examType = o.optString("exam_type"),
                        )
                    )
                }
            }
        }
    }

    suspend fun loadExams(): Result<List<TustExam>> = withContext(Dispatchers.IO) {
        runCatching {
            val r = objectCall("fetch_exams")
            if (!r.optBoolean("ok")) {
                if (r.optString("status") == "need_mfa") throw TustMfaRequiredException(r.optString("message"))
                error(r.optString("message", "考试安排加载失败"))
            }
            val arr = r.getJSONArray("items")
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(TustExam(o.optString("course"), o.optString("exam_type"), o.optString("date"),
                        o.optString("start"), o.optString("end"), o.optString("week"),
                        o.optString("place"), o.optString("seat"), o.optString("notice")))
                }
            }
        }
    }

    suspend fun loadClassroomCatalog(): Result<ClassroomCatalog> = withContext(Dispatchers.IO) {
        runCatching {
            val r = objectCall("fetch_classroom_catalog")
            if (!r.optBoolean("ok")) {
                if (r.optString("status") == "need_mfa") throw TustMfaRequiredException(r.optString("message"))
                error(r.optString("message", "教室目录加载失败"))
            }
            fun options(key: String, withCampus: Boolean): List<ClassroomOption> {
                val arr = r.getJSONArray(key)
                return buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(ClassroomOption(o.optString("code"), o.optString("name"), if (withCampus) o.optString("campus") else ""))
                    }
                }
            }
            ClassroomCatalog(options("campuses", false), options("buildings", true))
        }
    }

    suspend fun loadFreeClassrooms(campus: String, campusName: String, building: String, sections: String, dayplus: Int = 0): Result<List<FreeClassroomGroup>> = withContext(Dispatchers.IO) {
        runCatching {
            val r = objectCall("fetch_free_classrooms", campus, building, sections, dayplus, campusName)
            if (!r.optBoolean("ok")) {
                if (r.optString("status") == "need_mfa") throw TustMfaRequiredException(r.optString("message"))
                error(r.optString("message", "空闲教室加载失败"))
            }
            val groups = r.getJSONArray("groups")
            buildList {
                for (i in 0 until groups.length()) {
                    val group = groups.getJSONObject(i)
                    val arr = group.getJSONArray("items")
                    add(FreeClassroomGroup(group.getInt("section"), buildList {
                        for (j in 0 until arr.length()) {
                            val o = arr.getJSONObject(j)
                            add(FreeClassroom(o.optString("building"), o.optString("room"), o.optString("seats"), o.optString("floor")))
                        }
                    }))
                }
            }
        }
    }

    suspend fun loadClassroomUse(campus: String, building: String, date: String): Result<ClassroomUseResult> = withContext(Dispatchers.IO) {
        runCatching {
            val r = objectCall("fetch_classroom_use", campus, building, date, "", "", "", "")
            if (!r.optBoolean("ok")) {
                if (r.optString("status") == "need_mfa") throw TustMfaRequiredException(r.optString("message"))
                error(r.optString("message", "教室使用状况加载失败"))
            }
            val arr = r.getJSONArray("items")
            val rooms = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val weeks = o.optJSONArray("occupied") ?: JSONArray()
                    add(ClassroomUse(o.optString("room"), o.optString("code"), o.optString("seats"),
                        o.optString("type"), buildList { for (j in 0 until weeks.length()) add(weeks.getInt(j)) },
                        o.optString("occupied_text")))
                }
            }
            ClassroomUseResult(rooms, r.optString("date"), r.optInt("week"), r.optInt("section_count"))
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching { call("logout") }
        prefs.edit { remove("account") }
    }
}
