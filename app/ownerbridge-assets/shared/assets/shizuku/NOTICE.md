# Embedded Shizuku server — third-party notice

The phone and TV builds of PlanYourTV embed the Shizuku server so the parent-control owner
setup (device/profile owner without a factory reset) can start without the official Shizuku
manager app being installed. These files ship inside the APK as `assets/shizuku/`.

## Upstream project

- Project: Shizuku — https://github.com/RikkaApps/Shizuku
- Copyright (C) RikkaApps
- License: Apache License 2.0 (full text in the `LICENSE` file next to this notice)
- Upstream version bundled: 13.6.0

## Bundled files

| File | Status | Notes |
|---|---|---|
| `shizuku_manager.apk` | Unmodified upstream binary | Shizuku 13.6.0; MD5 `2b891fca8962006f82e6eaa92e7aee1c`, matches the upstream 13.6.0 release |
| `daemonizer` | This project's own code | Static ARM64 launcher that starts the server in an app_process; modeled on the upstream server-start mechanism, but not upstream code |
| `patch.dex` (per flavor) | Modified derivative of the upstream 13.6.0 dex | Rebuilt with baksmali/smali; changes listed below |

`tv/assets/shizuku/patch.dex` is bound to the TV application id (`com.planyourtv.tv`);
`phone/assets/shizuku/patch.dex` is bound to the phone application id (`com.planyourtv.phone`).

## Changes (Apache License 2.0 §4(b) notice)

`patch.dex` is rebuilt from the unmodified Shizuku 13.6.0 manager dex. This project changed:

1. The hard-coded manager package id (`moe.shizuku.privileged.api`) is replaced with the host
   application id, so the embedded server serves this app instead of the official manager.
2. The runtime permission request to the manager becomes an automatic grant, limited to the
   common permissions the installer already grants over its own adb connection.
3. The user-service CLASSPATH is assembled from `patch.dex` plus the bundled manager APK.

No other code paths were altered. The patch generation tooling is not distributed with the
public source.

The Shizuku project has not endorsed and does not support this embedded usage; the name
"Shizuku" is used only to identify the upstream work.

## 中文概要

本目录内嵌 Shizuku 13.6.0 服务端（Apache License 2.0）。`shizuku_manager.apk` 是官方未修改
二进制（MD5 与上游 13.6.0 一致）；`patch.dex` 是上游 dex 的修改版：把写死的 manager 包名
换成宿主应用 id、把权限请求改为自动授予（仅限安装器已通过 adb 授予的常见权限）、并把
user-service 的 CLASSPATH 拼成 `patch.dex` + 随包 manager APK。除上述改动外未修改其他代码。
上游项目未背书本用法。