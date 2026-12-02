# 上游同步

本仓库最初 fork 自 `CatVodTVOfficial/TVBoxOSC`。2026-12-02，`main` 从
`e8c12d2` 快进到 `q215613905/TVBoxOS` 的 `89ec1b7`。原版提交保存在
`original-20220718-e8c12d2` 标签中。

GitHub 仍将当前无法访问的 CatVod 仓库标为 fork 父仓库，因此 **Sync fork** 按钮
不会跟踪 `q215613905/TVBoxOS`。`Propose TVBoxOS upstream updates` 工作流每周
检查该源码仓库，也支持手动运行。发现新提交时，它更新同步分支并创建待审 PR。
审查并合入 PR 才会同步；工作流不会强推或自动合并 `main`。

仓库设置须允许 GitHub Actions 写入及创建 PR。若上游更新与自定义改动冲突，需在 PR
中解决冲突后再合并。
