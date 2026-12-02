# TVBox（xdewx 定制版）

本仓库 fork 自 [q215613905/TVBoxOS](https://github.com/q215613905/TVBoxOS)。
`custom` 是默认分支，保存自己的改动；`main` 只跟踪上游源码。
[xdewx/tvbox-builder 的 `custom` 分支](https://github.com/xdewx/tvbox-builder/tree/custom)
从本仓库 `custom` 的指定提交构建 APK。

## 仓库与分支

| 位置 | 用途 | 更新方式 |
| --- | --- | --- |
| [q215613905/TVBoxOS](https://github.com/q215613905/TVBoxOS) | 源码上游；它 fork 自 [llazyl/TVBox](https://github.com/llazyl/TVBox) | 上游维护 |
| [`xdewx/tvbox:main`](https://github.com/xdewx/tvbox/tree/main) | 上游跟踪分支，不放定制提交 | 切换到此分支后使用 **Sync fork → Update branch** |
| [`xdewx/tvbox:custom`](https://github.com/xdewx/tvbox/tree/custom) | 默认分支；自用 App 源码 | 功能 PR；审查后合入 `main` 的更新 |
| [xdewx/tvbox-builder](https://github.com/xdewx/tvbox-builder) | 默认 `custom` 维护构建；`master` 跟踪 j4Uq | 构建本仓库的 `custom` |
| [xdewx/tvbox-legacy](https://github.com/xdewx/tvbox-legacy) | 原 CatVod fork 的完整历史 | 保留，不再作为构建来源 |

旧仓库的 2022 年原版提交保存在
[`original-20220718-e8c12d2`](https://github.com/xdewx/tvbox-legacy/tree/original-20220718-e8c12d2)
标签中。fork 关系图与 Git 提交祖先关系图见
[builder README](https://github.com/xdewx/tvbox-builder#仓库关系)。

## 同步上游

1. 先打开 [本仓库的 `main` 分支](https://github.com/xdewx/tvbox/tree/main)，
   确认分支选择器显示 `main`，再点击 **Sync fork → Update branch**。
   仓库首页默认显示 `custom`，不要在该页面直接同步。
   不使用 **Discard commits**；若 GitHub 提示无法正常同步，先检查上游与 `main` 的差异。
2. 打开 [比较页面](https://github.com/xdewx/tvbox/compare/custom...main)，
   以 `custom` 为 base、`main` 为 compare 创建 PR。检查文件差异，解决冲突后合并。
3. 定制功能从 `custom` 拉功能分支，经 PR 合回 `custom`。
   builder 始终构建 `custom`，不会自动构建尚未合入的上游提交。

正常同步和合并保留提交历史；如果两边修改同一段代码，仍需人工解决冲突。
旧仓库的 GitHub fork 父仓库是当前无法访问的 CatVod，不能用它的原生按钮同步 q215613905。

## 接口配置字段

| 字段 | 含义 |
| --- | --- |
| `searchable` | 搜索：`0` 关闭，`1` 启用 |
| `filterable` | 首页筛选：`0` 关闭，`1` 启用 |
| `playerType` | 历史兼容配置：`0` 系统，`1` IJK，`2` EXO；实际可用播放器以当前版本为准 |
| `sites[].type` | 采集接口：`0` XML，`1` JSON，`3` Spider，`4` 远程接口 |
| `parses[].type` | 常见值：`0` 网页嗅探，`1` JSON 解析；其他类型以当前版本实现为准 |
| `lives` 参数 | `ua` 自定义 User-Agent，`epg` 节目单地址，`logo` 台标地址 |

## Flutter 多端首版

独立 Flutter 工程位于 [`flutter/`](flutter/)，Android、Linux 与 iOS 工程和构建/验证矩阵见 [`flutter/README.md`](flutter/README.md)。Flutter 首版支持 HTTPS TVBox `type=1` JSON API 和专用 51cg v4 适配器；其他 JS Spider、XML、JAR、Python 与 P2P 尚未接入。

以下是字段结构示例：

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
