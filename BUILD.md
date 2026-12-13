# 构建说明

## 本机环境

- JDK 21：`C:/Users/ftty/dev/jdk-21`
- Android SDK：`C:/Users/ftty/dev/android-sdk`
- compileSdk / targetSdk / build-tools：36
- minSdk：26
- Gradle：8.14.3
- Chaquopy Python：3.12（`C:/Users/ftty/AppData/Roaming/uv/python/cpython-3.12.16-windows-x86_64-none/python.exe`）
- Kotlin JVM target：17
- 版本：`gradle.properties` 中 `appVersionCode=4`、`appVersionName=1.2.0`

## 构建命令

在 Git Bash 中执行：

```bash
export JAVA_HOME="C:/Users/ftty/dev/jdk-21"
export ANDROID_HOME="C:/Users/ftty/dev/android-sdk"
export ANDROID_SDK_ROOT="C:/Users/ftty/dev/android-sdk"
export CHAQUOPY_PYTHON="C:/Users/ftty/AppData/Roaming/uv/python/cpython-3.12.16-windows-x86_64-none/python.exe"
./gradlew :app:assembleDebug :app:lintDebug --no-daemon
```

产物：`app/build/outputs/apk/debug/TustCampus-1.2.0-debug.apk`

Debug 包自动使用本机 debug keystore 签名，可直接安装。Release 构建需提供 `keystore.properties`：

```properties
storeFile=../your-release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

不要把 keystore 或口令提交到仓库。

## 离线测试

```bash
python tests/test_tust_cas.py
python tests/test_tust_bridge.py
```

测试不访问网络，共 36 个用例。

## 实测结果（2026-12-13）

- Python：26 + 10 个用例全部通过。
- Android：`:app:assembleDebug`、`:app:lintDebug` 均成功。
- APK 包名 `com.schedule.tust`，版本 `1.2.0`，最低 Android 8.0。
- APK SHA-256：`1a5ba9ea39a30ecb1a8abfeb28a7e2ece942b5ba4fdc818f0120905992103f6b`。
- 真机：启动进入校园中转，未自动加载教务；知到、U净、菜鸟入口均正常打开，无崩溃。
- 教务真实数据链路此前已验证：课表 12 门课/19 个时段，本学期成绩 1 条。

## 已知限制

- 当前为 Debug 包，未做 Release 混淆和正式签名。
- 知到当前是官方入口与本地提醒，不读取知到课程/作业 API。
- U净当前实现账号、余额、订单和饮水建单；扫码洗衣、支付、吹风蓝牙控制使用官方 U净。
- 菜鸟依赖淘宝登录态和风控策略，多账号及部分风控场景需要重新验证。
- 尚未完成 U净/菜鸟真实账号数据回归，需用户分别登录后验证。
- Gradle 8.14.3 有弃用提示，不影响当前构建。
