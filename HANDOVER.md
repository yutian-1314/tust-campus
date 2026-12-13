# 天科大校园助手 · 交接文档

更新日期：2026-12-13。当前版本 1.2.0，已从“登录直接进教务”改为“校园中转 + 按需连接教务 VPN”。

## 1. 当前状态

已实现：

- 登录后默认进入校园中转，不自动请求教务系统。
- 课表/成绩页先显示 VPN 说明，用户点击“已连接 VPN”后才加载。
- 知到：官方 WebView、App 跳转、本地学习提醒、重启恢复。
- U净：独立手机号验证码登录、Token 加密、余额、洗衣/饮水订单、饮水建单。
- 菜鸟驿站：淘宝短信登录、风控 WebView、身份码、待取包裹、取件码。
- 36 个 Python 离线测试通过；Android assembleDebug 和 lintDebug 通过。
- 已安装 iQOO Neo11 真机，四个入口页面冒烟正常，无崩溃。

APK：`app/build/outputs/apk/debug/TustCampus-1.2.0-debug.apk`

## 2. 关键架构

```text
app/src/main/java/com/schedule/tust/
  TimetableApp.kt / MainActivity.kt
  data/TustRepository.kt          教务会话与数据
  data/TustModels.kt
  data/Crypto.kt                  Keystore AES-GCM
  data/CainiaoRepository.kt       淘宝/菜鸟仓库
  data/ZhidaoReminderStore.kt     本地提醒
  data/ujing/UJingApi.kt          移植自原项目的 U净协议
  data/ujing/UJingRepository.kt
  cainiao/                        移植自原项目的淘宝/菜鸟协议
  notify/ZhidaoAlarmReceiver.kt
  notify/ZhidaoBootReceiver.kt
  ui/TustApp.kt                   登录、教务、我的
  ui/CampusScreens.kt             中转页、VPN 网关
  ui/ZhidaoScreen.kt
  ui/UJingScreen.kt
  ui/CainiaoScreen.kt

app/src/main/python/
  aes_cbc.py / tust_cas.py / tust_bridge.py
```

原项目研究副本在工作区 `SchedR-main/`，不属于 App 构建源码。

## 3. 教务接口与注意事项

课表：

`GET /student/courseSelect/thisSemesterCurriculum/ajaxStudentSchedule/weekLySchedule/callback/{week}`

- 1–24 周，按 `xkxx[].timeAndPlaceList` 解析。
- 返回 `dateList`、`allUnits`、`experimentList`。

成绩：

- `/student/integratedQuery/scoreQuery/thisTermScores/index`
- `/student/integratedQuery/scoreQuery/allPassingScores/index`
- `/student/integratedQuery/scoreQuery/schemeScores/index`

必须先读 index 提取动态 callback，再带 `X-Requested-With`、JSON Accept 和对应 Referer 请求。

关键修复：

- `_ensure_jw_session()` 所有分支必须返回 JSON 字符串；失败分支此前返回 dict，导致真机 `json.loads(dict)` 报错，现已修复并加测试。
- `TustRepository.restoreSession()` 只检查本地学号和 Cookie 目录，不访问教务网络。
- 登录成功回调必须写回 `auth`；`already_logged_in` 也按成功处理。
- 验证码提交以最终会话状态为准，不能只看 POST 返回。
- 1.1.1：课表/成绩检测到 `need_mfa` 时抛出专用异常，界面显示短信补验卡；发送验证码并提交成功后自动重新加载，不再只提供无意义的重试。

## 4. U净适配边界

协议来自原项目 `UJingApi`，网关 `https://phoenix.ujing.online/api/v1/`，业务码 ZA/BA/CA/DA/FA。

已移除原项目的天津工业大学默认服务主体 38057，当前主体从登录或扫码响应动态取得。未移植固定坐标、苑名、固定 MAC 和 2 小时洗浴档位。

当前原生支持：

- 短信/语音验证码接口（UI 提供短信）。
- 手机号验证码登录、Token 加密保存。
- 余额、洗衣运行订单、饮水历史订单。
- 饮水设备码切换主体并建单，UI 有二次确认。

官方 U净负责：扫码洗衣、支付、吹风蓝牙控制。包名 `com.midea.vm.washer`。

## 5. 菜鸟适配边界

移植原项目 `com.aggapp` 的淘宝协议核心，未带入拼多多/京东/顺丰/短信读取/更新服务。

- 登录：`login.m.taobao.com` H5 短信登录。
- MTOP：`h5api.m.taobao.com`，appKey 12574478，`_m_h5_tk` 两段式签名。
- 身份码：`mtop.cainiao.pickup.identity.getIdentityMessage`，使用 Code128 展示。
- 包裹：`mtop.cainiao.pickup.search.queryMultiStationPackages`。
- 取件码必须从包裹列表获取完整值，不能使用查询接口的脱敏值。
- 凭据使用 EncryptedSharedPreferences；已移除 Cookie/Token 调试输出。

## 6. 验证与后续

已验证：

- 36 个 Python 测试。
- assembleDebug、lintDebug。
- 真机中转页、知到、U净、菜鸟页面。

待用户账号验证：

- U净 短信登录、余额、订单、饮水建单。
- 菜鸟淘宝登录、身份码、待取包裹和取件码。
- 知到通知权限和实际提醒触发。

后续可选：

- U净 CameraX 扫码、原生支付、BLE 吹风。
- 知到课程/作业数据适配（需另行研究真实协议）。
- 教务课表缓存与当前周优先加载。
- Release 签名。
