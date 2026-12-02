# TVBox（xdewx 定制版）

本仓库维护 TVBox 应用源码。APK 由
[xdewx/tvbox-builder](https://github.com/xdewx/tvbox-builder) 从本仓库的指定提交构建；
构建流程与应用代码分别演进。

## 仓库关系

| 关系 | 仓库 | 说明 |
| --- | --- | --- |
| GitHub 登记的 fork 父仓库 | [CatVodTVOfficial/TVBoxOSC](https://github.com/CatVodTVOfficial/TVBoxOSC) | 当前无法访问；页面上的「Sync fork」仍指向它 |
| 应用源码同步目标 | [q215613905/TVBoxOS](https://github.com/q215613905/TVBoxOS) | 通过待审 PR 引入后续提交 |
| q215613905 的 fork 父仓库 | [llazyl/TVBox](https://github.com/llazyl/TVBox) | GitHub 仓库关系；它与 q215613905 已分别演进 |
| 自用打包仓库 | [xdewx/tvbox-builder](https://github.com/xdewx/tvbox-builder) | fork 自 [j4Uq/TVBoxOSC](https://github.com/j4Uq/TVBoxOSC) |

2022 年的原版提交保存在
[`original-20220718-e8c12d2`](https://github.com/xdewx/tvbox/tree/original-20220718-e8c12d2)
标签中。仓库 fork 关系和 Git 提交祖先关系的图见
[builder README](https://github.com/xdewx/tvbox-builder#仓库关系)。

## 通过按钮同步源码

| 仓库 | 推荐入口 | 实际同步目标 | 默认分支 |
| --- | --- | --- | --- |
| `xdewx/tvbox` | [Actions：Run workflow](https://github.com/xdewx/tvbox/actions/workflows/propose-upstream.yml) | `q215613905/TVBoxOS` | 仅在审查并合并 PR 后更新 |
| `xdewx/tvbox-builder` | [Actions：Run workflow](https://github.com/xdewx/tvbox-builder/actions/workflows/propose-upstream.yml) | `j4Uq/TVBoxOSC` | 仅在审查并合并 PR 后更新 |

1. 打开 [Actions · Propose TVBoxOS upstream updates](https://github.com/xdewx/tvbox/actions/workflows/propose-upstream.yml)，点击 **Run workflow**。工作流也会每周检查一次。
2. 有新提交时，工作流把 q215613905 的 `main` 更新到独立同步分支，并创建面向本仓库 `main` 的 PR；没有更新时不会改动分支。
3. 审查 PR 的文件差异，处理冲突并确认应用行为后再合并。工作流不会自动合并，也不会强推 `main`。

GitHub 页面自带的 **Sync fork** 按钮只同步登记的 fork 父仓库，
不能用来同步 q215613905；添加本地 Git remote 也不会改变按钮的目标。
GitHub 对正常「Update branch」操作会合入父仓库提交，冲突时要求通过 PR
解决，详见 [GitHub 官方说明](https://docs.github.com/en/pull-requests/how-tos/work-with-forks/syncing-a-fork)。
不要使用强推或重置分支来代替合并。

自有功能建议通过功能分支和 PR 合入 `main`，让每次上游同步都能审查差异。
PR 同步保留已有提交记录；如果人工解决冲突时误删了代码，仍需要从历史提交恢复。
当前 `main` 尚无分支保护规则，不能防止有写权限的人手动强推或删除分支。
更详细的历史与工作流说明见 [UPSTREAM.md](UPSTREAM.md)。
打包仓库的同步入口见 [builder README](https://github.com/xdewx/tvbox-builder#同步与构建)。

## 接口配置字段

| 字段 | 含义 |
| --- | --- |
| `searchable` | 搜索：`0` 关闭，`1` 启用 |
| `filterable` | 首页筛选：`0` 关闭，`1` 启用 |
| `playerType` | 历史兼容配置：`0` 系统，`1` IJK，`2` EXO；实际可用播放器以当前版本为准 |
| `sites[].type` | 采集接口：`0` XML，`1` JSON，`3` Spider，`4` 远程接口 |
| `parses[].type` | 常见值：`0` 网页嗅探，`1` JSON 解析；其他类型以当前版本实现为准 |
| `lives` 参数 | `ua` 自定义 User-Agent，`epg` 节目单地址，`logo` 台标地址 |

以下是原有接口配置示例，展示字段结构：

```json
{
  "spider": "./your.jar",
  "wallpaper": "./api/img",
  "sites": [],
  "parses": [],
  "hosts": [
    "cache.ott.ystenlive.itv.cmvideo.cn=base-v4-free-mghy.e.cdn.chinamobile.com",
    "cache.ott.bestlive.itv.cmvideo.cn=ip"
  ],
  "lives": [],
  "rules": [],
  "doh": [
    { "name": "騰訊", "url": "https://doh.pub/dns-query" },
    { "name": "阿里", "url": "https://dns.alidns.com/dns-query" },
    { "name": "360", "url": "https://doh.360.cn/dns-query" }
  ]
}
```
