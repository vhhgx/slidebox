# Slidebox

一个基于 Jetpack Compose 的 Android 相册整理与 SMB/FTP 文件同步应用。

## 当前能力

- 手机相册和 SAF 本地目录作为同步对象
- 多个 SMB/FTP 账号和独立同步规则
- 手机到远程、远程到手机、双向同步
- 同步预览、进度、取消、失败明细和安全重试
- 逐文件冲突选择：保留两份、优先手机、优先 NAS 或跳过
- 源端回收站保护：复制并完成大小校验后才允许回收源文件
- 批量删除熔断：按数量及单个相册比例暂停，批准指纹与实际文件集合严格匹配
- 统一同步回收站：追踪手机系统回收站、SAF 本地目录和 NAS 回收项
- NAS/SAF 回收项恢复、冲突处理、永久清理和 7/30/90 天保留期
- Room 同步历史和文件级明细
- Android 14 完整照片授权和“仅选择的照片”授权
- 可选后台双向同步：15/30 分钟、1/6 小时，可限制 Wi-Fi 和充电状态
- 后台同步结果、待授权删除、批量删除熔断和自动清理通知

## 本地验证

```bash
./gradlew testDebugUnitTest
./gradlew :app:assembleDebugAndroidTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Debug APK：`app/build/outputs/apk/debug/app-debug.apk`

Android test APK：`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`

## Android 测试

连接 Android 11+ 真机或启动模拟器后执行：

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:connectedDebugAndroidTest
```

当前 Android instrumentation 测试包括：

- 当前 Room schema 的同步账号、规则和文件级历史写入
- Room v1 到 v8、v2 到 v8、v7 到 v8 的迁移链

## SMB/FTP 真机验收

完整场景和证据模板见：

- `sync-engine-reliability-acceptance.md`
- `sync-engine-reliability-evidence.md`

验收至少需要：

- Android 11+ 真机并授予照片读取权限
- 可读写、可创建目录、可上传下载和重命名的 SMB 服务端
- 可读写、可创建目录、可上传下载和重命名的 FTP 服务端
- 3 张图片的小相册，以及 300 张以上的大相册

重点检查网络失败、账号失败、远程回收失败和取消同步时，源端文件不会被误删。

## 后台双向同步

在“同步设置”的“后台双向同步”开关中启用后，应用会使用 WorkManager：

- 只执行启用的 `TWO_WAY` 规则。
- 开启后立即执行一次，之后按 15/30 分钟、1/6 小时配置检查。
- 可配置仅 Wi-Fi 和仅充电时运行；Wi-Fi 模式会额外检查真实 Wi-Fi 传输类型。
- 后台不能直接弹出 Android 系统回收站确认；遇到需要授权的本地回收时会保留待授权状态，打开应用后再处理。
- 达到删除数量或单相册比例阈值时，后台任务会暂停且不自动重试；打开应用重新扫描并确认完全相同的删除计划后才会执行。
- 关闭开关会取消周期任务和未开始的立即任务。

## 同步回收站

- SMB/FTP 和 SAF 本地目录回收会保存真实的回收路径，支持恢复到原位置。
- 同名冲突支持保留两份、覆盖现有文件或跳过；覆盖前会先保护现有文件。
- NAS/SAF 项目支持 7、30 或 90 天保留期，每日自动清理固定要求 Wi-Fi 且正在充电。
- Android 11 及以上使用系统回收站恢复；系统相册的实际到期时间由 Android 管理，不承诺跟随应用的 7/30/90 天设置。
- Android 10 没有同等的系统回收恢复能力，本地媒体删除不会显示为可恢复项目。
- 升级前已经存在于 `.slidebox_trash/`、但没有 v8 索引记录的旧文件不会被猜测路径或自动永久清理。

## 安全边界

账号密码使用 Android Keystore 加密保存。存在可恢复 NAS 项目时会阻止删除对应账号，避免丢失恢复凭据。当前 FTP 实现是明文 FTP，不提供传输加密；正式公开发布前应增加 FTPS，或明确限制在可信局域网内使用。SMB/FTP 真实服务端行为不能只用 JVM 单元测试替代，必须完成真机验收后再发布。
