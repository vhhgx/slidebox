# Android 依赖基线

升级 Wrapper 时，按 [Gradle 官方校验表](https://gradle.org/release-checksums/)
中对应版本的 Binary-only ZIP 更新 `distributionSha256Sum`。

## 生成与审查

在可信环境中从仓库根目录运行以下命令。只在初始化或有意更新依赖时写入基线。

```sh
./gradlew --write-locks --write-verification-metadata sha256 :app:dependencies
```

核对 `app/gradle.lockfile` 中各变体的直接和传递依赖版本，并审查
`gradle/verification-metadata.xml` 中新增的插件、元数据和产物摘要。
首次生成记录的是实际下载内容，需用发布方提供的校验值或独立可信来源复核。
两份文件随依赖变更一起纳入版本控制。CI 只读取基线。

## 验收

1. 在干净检出和空 Gradle 缓存下执行 Android CI 的 verify 作业。若有仅在任务执行时
   解析的依赖，在可信环境对对应任务追加上述写入参数，审查差异后再次验证。
2. 在一次性工作副本中保留成功构建的缓存，将验证文件中
   `com.android.tools.build:gradle` 对应插件 JAR 的 SHA-256 改为 64 个零。
3. 运行 `./gradlew --offline --dependency-verification strict help`。
   预期退出码非零，且校验报告指出该 JAR 的实际摘要与期望值不符。
   缓存缺失或其他构建错误不能算作通过。还原摘要后同一命令应成功。
