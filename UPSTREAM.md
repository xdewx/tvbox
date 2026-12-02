# 上游同步

本仓库 fork 自 `q215613905/TVBoxOS`。`main` 跟踪它的 `main`，`custom`
承载自己的代码；构建仓库只读取 `custom`。

在 GitHub 的 `main` 页面使用 **Sync fork → Update branch** 后，从 `main`
向 `custom` 创建待审 PR。合并前检查构建、定制逻辑和冲突解决结果。
不要使用 **Discard commits**、重置或强推来同步。

原 `xdewx/tvbox` 仓库已改名为 `xdewx/tvbox-legacy`，完整历史和
`original-20220718-e8c12d2` 标签保留在那里。旧仓库的 GitHub fork
父仓库是 CatVod；它的原生 Sync fork 按钮不跟踪 q215613905。
