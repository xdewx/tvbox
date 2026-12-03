# TVBox Flutter

独立于根目录 Android 工程的 Flutter 多端首版。要求 Flutter 3.47 或更高版本和 Dart 3.13 或更高版本。

## 配置导入

首页可粘贴配置 JSON、输入 HTTPS 配置 URL，或从设备选择 JSON 文件。支持：

- TVBox `type: 1` HTTPS JSON API，常用 `ac=list`、`ac=detail&ids=...` 和 `class`、`list`、`vod_*` 字段。
- Android IPA-366 的 51cg v4 配置：`key=51cg`、`type=3`、`api` 路径以 `/51cg-v4.js` 结尾。Flutter 用固定域名上的 Dart 适配器读取分类、文章卡片和 `.dplayer[data-config]` 中的 HTTPS HLS 地址，不执行配置中的远程 JS。

配置 URL 默认执行标准 HTTPS 证书验证。导入弹窗可选择“仅本次允许不受信任证书”：只对本次输入的配置 URL 请求生效，默认关闭、不保存；仅在确认信任该配置服务器时启用。启用例外时不跟随重定向；其他情况下也拒绝跨源重定向。例外不会用于配置中的数据源 API、51cg 页面、媒体播放、下载或其他请求，后续请求仍按标准证书验证。粘贴 JSON 和本地文件导入不受此选项影响。自制 fixture 可用于测试，不要求访问 51cg 实际媒体。

## 构建

在 `flutter/` 目录执行：

```sh
flutter pub get
flutter analyze
flutter test
flutter build apk --release --split-per-abi --target-platform android-arm64
flutter build linux --release
```

Android 产物为 `build/app/outputs/flutter-apk/app-arm64-v8a-release.apk`。当前 Gradle release 配置使用 Flutter 模板的 debug 签名，因此 APK 可供侧载验收，不可作为商店发布签名。

`flutter test` 中 HTTPS 证书边界测试会调用 PATH 中的 `openssl` 临时生成自签名测试证书；证书和私钥只写入系统临时目录，测试结束时删除，不输出其内容。

Linux 构建需要 Flutter Linux 桌面依赖（clang、CMake、Ninja、GTK development headers）和 `libmpv-dev`。Ubuntu/Debian 主机可通过系统包管理器安装 `libmpv-dev` 后执行 `flutter build linux --release`。没有系统安装权限时，可把兼容当前发行版/架构的 deb 解包到项目内目录；下面是本轮 Ubuntu 26.04 x86_64 验证过的命令：

```sh
mkdir -p .linux-deps/root
cd .linux-deps
apt download libmpv-dev libmpv2 libmujs3 liblua5.2-0 libsndio7.0 libsixel1 libxpresent1
for deb in ./*.deb; do dpkg-deb -x "$deb" root; done
cd ..
mpv_pc="$PWD/.linux-deps/root/usr/lib/x86_64-linux-gnu/pkgconfig/mpv.pc"
sed -i '/^Requires.private:/d' "$mpv_pc"
sed -i "s|^prefix=/usr$|prefix=$PWD/.linux-deps/root/usr|" "$mpv_pc"
PKG_CONFIG_PATH="$PWD/.linux-deps/root/usr/lib/x86_64-linux-gnu/pkgconfig:/usr/lib/x86_64-linux-gnu/pkgconfig:/usr/lib/pkgconfig" \
LD_LIBRARY_PATH="$PWD/.linux-deps/root/usr/lib/x86_64-linux-gnu:/usr/lib/x86_64-linux-gnu" \
LIBRARY_PATH="$PWD/.linux-deps/root/usr/lib/x86_64-linux-gnu:/usr/lib/x86_64-linux-gnu" \
flutter build linux --release
```

本地 `mpv.pc` 移除了仅适用于静态依赖枚举的 `Requires.private`；共享库本身仍由 `libmpv.so.2` 的动态依赖表关联。打包后的 Linux bundle 仍依赖系统可加载 `libmpv.so.2`；在用户目录运行时也需将解包目录加入 `LD_LIBRARY_PATH`，或在目标机安装系统包。此方法只验证当前 x86_64 Ubuntu 主机，其他发行版需下载匹配本机 ABI 的包。

iOS 工程位于 `ios/`。仅在 macOS/Xcode 和有效签名环境执行：

```sh
flutter build ios --release
```

Linux 主机不能验证 iOS 构建、安装或签名。

## Android 本地 HTTPS 媒体验收 fixture

`tool/create_media_fixture.sh` 用 FFmpeg 生成 20 秒测试图案 MP4 和普通未加密 HLS VOD，并用 OpenSSL 生成只对 AVD 网关 `10.0.2.2` 有效的本地 CA/服务器证书。默认所有 fixture 文件写入 `${XDG_CACHE_HOME:-$HOME/.cache}/tvbox-ipa-367-media-fixture`，目录权限为 `700`，私钥权限由 `umask 077` 限制。不要把私钥提交到仓库或安装测试 CA 到日常设备。以下步骤会把该测试 CA 安装到专用 AVD 的系统信任库，应用继续使用默认 TLS 证书验证。

先用可写系统 overlay 启动专用 SwiftShader AVD（保留用户数据）：

```sh
emulator -avd IPA368_QA_SwiftShader -no-window -no-audio \
  -gpu swiftshader_indirect -writable-system -no-snapshot -no-snapshot-save
```

在 `flutter/` 目录生成媒体并将 CA 安装进 AVD：

```sh
bash tool/create_media_fixture.sh
FIXTURE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/tvbox-ipa-367-media-fixture"
adb root
adb remount
# remount 提示需重启时，重启后再次 root/remount，再继续安装证书。
adb reboot
adb wait-for-device
adb root
adb remount
cert_hash="$(openssl x509 -in "$FIXTURE_DIR/root-ca.crt" -subject_hash_old -noout | head -1)"
adb push "$FIXTURE_DIR/root-ca.crt" "/system/etc/security/cacerts/${cert_hash}.0"
adb shell chmod 0644 "/system/etc/security/cacerts/${cert_hash}.0"
adb shell restorecon "/system/etc/security/cacerts/${cert_hash}.0"
adb reboot
adb wait-for-device
adb shell svc wifi enable
python3 tool/media_fixture_server.py --root "$FIXTURE_DIR" \
  --cert "$FIXTURE_DIR/server.crt" --key "$FIXTURE_DIR/server.key"
```

App 中从“配置 URL”导入 `https://10.0.2.2:8443/config.json`。Android Emulator 的 `10.0.2.2` 会连接主机 loopback，因此 fixture 服务默认只监听 `127.0.0.1`。如显式指定 `--host` 对外监听，端口可能被局域网访问，只能在可信隔离网络使用。发现页提供一个“Fixture”分类和“Generated MP4 and HLS”条目；打开详情可分别选择 MP4/HLS 播放，条目下载按钮保存首个 MP4 地址。进入“离线”页确认任务完成，再以系统设置启用飞行模式并点本地文件播放按钮验证离线读取。结束后关闭服务并删除 `$FIXTURE_DIR`；AVD 重置可移除测试 CA。

## 下载与离线限制

- 当前支持 HTTPS 单文件和未加密 HLS VOD；HLS master playlist 选择首个变体，支持普通 TS/fMP4 初始化段。
- 含 `BYTERANGE`、加密 key、独立音轨/字幕的 HLS、直播列表、断点续传和后台下载不支持。`BYTERANGE` 会明确标记下载失败，不会生成错误的离线索引。
- 下载是前台单次任务，不报告百分比、不支持暂停/续传。任务状态会持久化；应用退出后仍为 `downloading` 的任务在下次读取时转为“应用关闭时下载中断”，需重新下载。
- 完成文件保存在应用支持目录，下载任务和配置状态保存在本地偏好存储。

## 本轮验证

- `flutter analyze`：通过，无问题；`flutter test`：14 项通过，覆盖 type=1 JSON API、51cg 搜索/页面契约、下载完成和中断重启持久化、HLS BYTERANGE/live playlist 拒绝，以及配置 URL TLS 例外边界。
- 最新 Android arm64/x86_64 APK 均构建成功，均为 Flutter 模板 debug 签名的 release build。x86_64 SwiftShader AVD 从 App UI 导入本地 HTTPS JSON 源，打开分类/条目详情，MP4 与 HLS 请求均经 TLS 成功，屏幕计时分别推进到 `0:03/0:20` 和 `0:04/0:20`。主动下载 MP4 后任务显示“已完成”，开飞行模式后从离线页播放，计时推进到 `0:03`；离线播放期间服务端无新增媒体请求。SwiftShader 上视频画面仍为黑色，因此只确认解复用/计时推进和离线读取，未确认可见视频帧正确渲染。
- Linux release 构建成功，采用上述用户目录解包依赖方式；设置本地 `LD_LIBRARY_PATH` 后启动 smoke check 保持运行 8 秒。
- 当前主机是 Linux；GitHub 仓库没有在线 macOS Actions runner，未验证 iOS 构建、签名或安装。

本项目位于 AGPL-3.0 仓库中；复用代码或资产时保留许可证与来源信息，并履行对应源码提供义务。
