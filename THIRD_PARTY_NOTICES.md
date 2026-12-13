# 第三方组件与许可

本项目构建使用以下主要依赖，各自遵循其上游许可证：

- AndroidX / Jetpack Compose / Material Components：Apache-2.0
- AndroidX Security Crypto：Apache-2.0
- Kotlin / kotlinx.coroutines / kotlinx.serialization：Apache-2.0
- OkHttp / Okio：Apache-2.0
- ZXing Core：Apache-2.0
- Chaquopy：以所使用发行包附带的许可条款为准
- Python 3.12 标准库：Python Software Foundation License
- Android Gradle Plugin / Gradle：Apache-2.0

## 原项目代码来源

U净协议核心参考自 SchedR（`Alansmaolt/SchedR`），其仓库声明 MIT License，另有 `USE-POLICY.md` 使用限制，使用前应自行核对。

菜鸟驿站淘宝协议核心移植自 SchedR 中的 `com.aggapp` 模块。该模块源自 `njpemo/MaShangQu-APP`（MIT License，Copyright (c) 2026 MaShangQu contributors）。本次仅保留淘宝/菜鸟链路，未包含拼多多、京东、顺丰、短信读取或原模块更新服务。

依赖版本见 `gradle/libs.versions.toml` 和 `app/build.gradle.kts`。
