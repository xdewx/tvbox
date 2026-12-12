# Android 定制工程

工作基线是 `custom`。`main` 用于跟踪上游，正常定制改动从 `custom` 派生，PR 也指向 `custom`。同步上游前先读 [UPSTREAM.md](UPSTREAM.md)，保留定制提交，分开处理同步与功能变更。

## 定位改动

- 从 [Gradle 模块清单](settings.gradle) 与 [应用构建配置](app/build.gradle) 确认变体。`app/src/main/` 放通用代码。检查 `mode` 维度、ABI 和 sourceSets 后再调整 `app/src/normal/` 或 `app/src/python/`，尤其是加载器的实现。
- `player/`、`quickjs/`、`pyramid/` 各有独立构建边界。涉及跨端行为时说明输入、预期输出和错误处理，在对应端复现。其他客户端和调试工具独立维护。

## 验证

- 先用 `./gradlew :app:tasks --all` 核对可用变体和本地测试任务。选择受影响的 debug 变体，改共享代码时同时考虑 Java 与 Python 两组。
- 下载相关行为从 [下载用例](app/src/test/java/com/github/tvbox/osc/download/) 和 [离线夹具](app/src/test/resources/download/) 选回归场景，覆盖取消、重试或分段边界。不要依赖外部媒体站点作为唯一验证。
- [构建工作流](.github/workflows/test.yml) 含发布构建步骤。说明已执行的编译、单元测试与设备验证，避免仅凭构建结果断定播放或下载行为正确。
