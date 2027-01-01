# PlanYourTV 安装说明（给 AI 助手）

你在帮用户把 **PlanYourTV** 安装到 Android 电视上，并让它成为开机进入的桌面。PlanYourTV 是一个开源的 Android TV 儿童时间管理桌面，基于 Aerial，支持定时规则、单次计时、学习模式、答题解锁、本地题库，以及可选的多服务商 AI 出题（DeepSeek、GLM、Kimi 等）。如果用户要装的是**手机 / 平板版**（装在孩子手机或平板上的儿童桌面），安装流程和电视完全不同：直接执行下面的「手机 / 平板版安装（ADB）」，不要套用电视的无线 ADB 步骤。

本文写给能在用户电脑上执行命令的 AI 助手，例如豆包电脑版 / 豆包工作版、WorkBuddy、千问电脑版、Claude Code、Codex、Cursor 或 Trae。手机版、网页版聊天只能把步骤告诉用户，不能执行命令；遇到这种情况，请直接让用户换到电脑版。

- 项目主页：https://github.com/heimi51168/planyourtv
- Gitee 下载（国内优先，速度更快）：https://gitee.com/liurumbo/planyourtv/releases
- 官网备用下载：https://planyourtv.me/download/
- 手机家长端（可选，Android 7.0+）：优先从上面的 Gitee Release 下载 `planyourtv-parent.apk`
- 手机/平板版（可选，与电视同版本）：`planyourtv-phone.apk`，包名 `com.planyourtv.phone`，是给 Android 5.0+ 孩子手机/平板使用的完整儿童桌面，独立签名；它不是电视 APK，也不是手机家长端，不要装到电视上。完整安装步骤见「手机 / 平板版安装（ADB）」，所有者授权差异见「手动兜底」第 5 节的「防卸载」小节
- 支持系统：Android TV 5.0+（API 21+）；Android 4.x 不支持；不需要 root
- 版本：以 GitHub Release 的 https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt 为准；Gitee 是同一版本的国内镜像，下载 APK 时优先用 Gitee；Gitee 没有该版本或打不开时，再用官网，最后用 GitHub。官网可能因部署延迟落后，版本不一致时不要安装官网旧包。不要使用任何文档里写死的版本号
- 上游与致谢：基于 Aerial（MIT）；感谢 pengchujin 与 Aerial 贡献者。详见项目 README、LICENSE 和 NOTICE。

## Agent 最快执行协议（先读这一节）

目标：用最少轮次完成安装和授权。不要先探测环境，不要手动扫描网段，不要把安装器已经包含的 adb 步骤重做一遍。PlanYourTV 内置 Shizuku：安装器一条命令就会完成「连上 → 安装 → 启动 → 启动内置 Shizuku 自动授权 → 验收」，**安装前后都不要逐项探测权限或手动 `pm grant`**；只有安装器报退出码 40 或应用状态页显示某项没开启时，才按第 5 节手动补。下面按顺序做。

**目标是手机 / 平板版时**：Windows 直接运行 `install-phone-windows.bat -NonInteractive`（命令和退出码见「手机 / 平板版安装（ADB）」的「原生安装器」），它负责「识别 USB 手机 → 下载校验 → 安装 → 启动 → 运行内置 Shizuku 助手」，看到 `Shizuku is running` 就结束，不要再手动执行手机章节的 adb 命令。退出码 0 成功；11 让用户在手机上允许 USB 调试后重跑；22 让用户打开「禁止权限监控」后重跑；10 用 `-Serial` 指定；21 停止（Android 5/6 走手动兜底）；30 停止并贴输出；40 已装但助手没起来，贴输出并按 3.1–3.12 兜底。下面的电视发现 / 无线连接步骤对手机不适用。macOS / Linux 或安装器失败时才走手机章节的 1–6 节手动步骤。

1. **下载一次，直接安装。** 用户已经给了电视 IP（Windows 10/11）时，**跳过发现**，直接执行：

```powershell
$dir = Join-Path $env:TEMP "planyourtv-install"
$base = "https://planyourtv.me/tools/windows"
New-Item -ItemType Directory -Force $dir | Out-Null
curl.exe -fL "$base/install-tv-windows.bat" -o "$dir\install-tv-windows.bat"
curl.exe -fL "$base/install-tv-windows.ps1" -o "$dir\install-tv-windows.ps1"
& "$dir\install-tv-windows.bat" -TvIp <IP> -NonInteractive
"EXIT=$LASTEXITCODE"
```

默认跳过安装后的 dex 编译（约 30 秒），这是最快的路径；只有用户明确想要更顺滑的首启体验时才加 `-Compile`。`-NoCompile` 仍可传，但已无作用。用户没给 IP 时，才先跑一次只读发现 `& "$dir\install-tv-windows.bat" -DiscoverOnly -Json -NonInteractive`；从 stdout 的 JSON 里取唯一一台 `status == "device"` 的 IP（新版安装器同时给出 `usableCount`，等于 1 时就是它；连接不上的端口已归入 `ignored`，不要从 `ignored` 里挑设备），再用上面的命令。macOS / Linux 用 `install-unix.sh --ip <IP> --non-interactive`（见「快速路径」）。`-NonInteractive` 不能省：它让授权等待立刻返回退出码 11，而不是空等 60 秒。

2. **看退出码直接行动**（同一条命令最多修一次、重跑一次，不要反复探测）：

| 退出码 | 立即动作 |
|---|---|
| 0 | 成功。把安装器最后一段摘要和 `EXIT=0` 贴给用户，结束。 |
| 11 | 电视正在等授权。告诉用户在电视弹窗里勾选「始终允许」→「允许」（没弹窗就请用户重新开关一次无线 ADB 或重新打开开发者选项里的 USB 调试）。用户确认后，**原命令重跑一次**。不要去查电脑或 adb。 |
| 10 | 多台电视。把候选的 model / ip / android 列给用户，等用户选，再用 `-TvIp` 或 `-Select N`，不要猜。 |
| 20 | 先只看 stderr 最后 30 行：含 `cannot connect to daemon` / `failed to start daemon` / `could not read ok from ADB Server` → 本机 adb 服务问题。新版安装器会自动 `adb start-server` 重连一次；仍失败就请用户关闭 scrcpy 等占用 5037 端口的工具（或执行 `adb kill-server`），再重跑一次。含 `failed to authenticate` / `unauthorized` 按 11 处理。其余 → 请用户确认电视已唤醒、无线 ADB 已开、IP 正确、和电脑在同一 Wi-Fi，再重跑一次。 |
| 30 | 安装失败。停止，把原始输出和日志路径原样贴给用户，不要自行改脚本硬闯。 |
| 40 | 已安装但验收失败。停止，把摘要和原始输出贴给用户，按「验收」排查；不能说成功。 |
| 2 | 参数或本机环境错误。按报错修参数 / 路径后重跑。 |

3. **只有这种情况才改脚本：** 退出码 20，stderr 里是本机 adb 服务起不来，并且安装器脚本里有**未被注释掉**的 `$psi.EnvironmentVariables` 调用（用 `Select-String -Path "$dir\install-tv-windows.ps1" -Pattern '^\s*[^#\s].*\$psi\.EnvironmentVariables'`；修复版只在注释里提到它，不会命中）。这是旧版安装器的已知缺陷：环境里存在只差大小写的重复变量（如 `HTTP_PROXY` 和 `http_proxy`）时，adb 子进程会拿到空环境。修复是删掉那些读写、让子进程继承完整环境（设备命令本来就都带 `-s`，不需要剥离 `ANDROID_SERIAL`），然后重跑一次。**其它报错一律不要猜着改脚本。**

4. **不要做**：不要为了“排查”重复跑 `adb devices` / `adb connect`，不要自己扫网段，不要重下脚本，不要通读整份日志；只有退出码非 0 才看 stderr 末尾和日志路径。下面的详情只按需查阅，不要一开始全读。

## 0. 必须遵守的规则

1. **先运行原生安装器。** Windows 10/11 用 `install-tv-windows.bat`，macOS/Linux 用 `install-unix.sh`（见下面的「快速路径」）。安装器负责发现电视、选择、下载、安装、启动内置 Shizuku 自动配置权限和验收（Android 7+）；不要自己扫描网段、猜 IP 或逐条重写它已经做的步骤。只有安装器确实不适用时，才用后面的手动兜底步骤。
2. **亲自在用户的电脑上运行命令**，不要只列步骤。每一步都看真实输出，不要猜。
3. **不要假装成功。** 最后必须完成「验收」，把原始输出和退出码贴给用户。没有看到输出，就不能说装好了。
4. **安装 PlanYourTV。** 推荐在用户的电脑上运行本项目安装器，APK 优先从 Gitee Release 获取（国内速度更快），Gitee 不可用时再用 `https://planyourtv.me/download/`；其他安装方式由用户选择，本项目未逐一验证。PlanYourTV 本身就是桌面，但 Android 允许同时安装多个桌面，只有一个默认桌面。安装器会检测其他第三方桌面并默认保留，安装照常继续；装好后把 PlanYourTV 设为默认桌面。**未经用户明确要求，不要卸载任何第三方桌面。** 只有用户明确要求清理时，才使用安装器的 `--remove-launchers` / `-RemoveLaunchers` 或手动卸载；这会删除对方数据，必须先征得同意。
5. **不要卸载、停用或修改任何系统应用**，包括电视自带桌面。不要恢复出厂设置，不要删除电视上的文件。只能删除这次安装自己下载的临时 APK。**唯一例外**是下面「可选：禁用语音助手（电视 / 手机 / 平板）」：只有在用户明确同意后，才能用该节指定的 `policy-assistant` 脚本，处理它列出的品牌/机型和已验证的行；其他任何 `pm disable` / `pm uninstall` 仍然禁止。
6. **重启电视前先征得用户同意。** 需要用户在电视上按遥控器时，明确告诉他按哪个键、选哪一项。
7. **失败先停下来。** 保留命令、退出码和完整原始输出给用户看。需要更换 APK、安装其他工具或修改系统设置时，先征求用户同意，不要自行硬闯。只有符合下面「失败处理」的条件（例如有源码且用户同意）才继续修脚本。
8. **不要猜电视。** 有多台电视时，把候选列表给用户选；电视未授权时，让用户在电视上确认。不要猜 IP、配对码或品牌。
9. **不要设置或询问用户的家长 PIN，也不要询问 AI 出题的 API Key。** 安装完成后让用户自己在电视上修改默认 PIN，并保存一次性恢复码；AI 出题的 Key 由家长自己在手机设置页填写。

## 手机家长端（可选）

电视装好后，家长可以用 Android 7.0+ 手机安装一个可选的家长端壳，用它扫码打开电视上的家长中心，之后不用每次重新扫码。它不是电视 APK，**不要装到电视上**；不装也不影响电视端使用。

- 下载（优先 Gitee，速度更快）：先在 Gitee Release 选择与 `version.txt` 相同的版本，再下载其中的 `planyourtv-parent.apk`：`curl -fL -o planyourtv-parent.apk "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/planyourtv-parent.apk"`
- 官网备用：https://planyourtv.me/download/planyourtv-parent.apk
- GitHub 回退：https://github.com/heimi51168/planyourtv/releases/latest/download/planyourtv-parent.apk
- 校验值：同一版本的 `SHA256SUMS`（Gitee Release 或官网下载目录）
- 安装：手机和电视连同一个 Wi-Fi。用手机浏览器打开下载链接，按系统提示允许浏览器安装未知应用；如果浏览器没有直接打开安装器，到手机的「文件管理 / 下载」里打开刚下载的 APK。
- 配对：打开家长端，扫描电视「家长中心」页面上的二维码。地址会保存在手机上，下次直接进入。
- 如果 Agent 不能操作手机，把下载链接和以上步骤原样发给用户。不要让用户从第三方站点下载 APK，也不要尝试把家长端安装到电视上。

## 手机 / 平板版安装（ADB）

这一节只用于**手机 / 平板版**（`planyourtv-phone.apk`，包名 `com.planyourtv.phone`），即装在孩子手机 / 平板上的儿童桌面。目标是电视时跳过本节，继续看下面的「快速路径」和电视手动步骤。它不是装在家长手机上的「手机家长端」（`planyourtv-parent.apk`），两者不要混淆；也不要装到电视上。

已实测品牌：**小米 / Redmi / POCO、OPPO（含 realme / OnePlus）、vivo（含 iQOO）、荣耀 Honor、联想 Lenovo**。其他品牌没有实测，按通用路径执行；没有实测过的品牌，不要宣称某项设置已经验证成功。

### 原生安装器（Windows 10/11，优先）

Windows 上先运行手机版原生安装器，不要手拼 adb 命令。它和电视版安装器同级：找到 USB 手机 → 从 Gitee（其次官网、GitHub）下载并校验 `planyourtv-phone.apk` → 原地安装并记录安装来源 → 启动应用 → 等内置 Shizuku 脚本出现并运行。看到 `Shizuku is running; the app is applying permissions and the owner attempt.` 就结束；Device Owner、账号冲突、恢复出厂设置不在安装器里处理，结尾摘要会提示用户在应用内处理。

```powershell
$dir = Join-Path $env:TEMP "planyourtv-phone"
New-Item -ItemType Directory -Force $dir | Out-Null
$base = "https://planyourtv.me/tools/windows"
curl.exe -fL "$base/install-phone-windows.bat" -o "$dir\install-phone-windows.bat"
curl.exe -fL "$base/install-phone-windows.ps1" -o "$dir\install-phone-windows.ps1"
& "$dir\install-phone-windows.bat" -NonInteractive
"EXIT=$LASTEXITCODE"
```

`-NonInteractive` 不能省：多台设备立即退出 10，未授权立即退出 11，不会空等。常用参数：`-Serial <serial|ip:5555>`（多台设备、或已建立无线连接时指定；不带时只有一台 USB 设备才能自动选择）、`-Wireless`（先用 USB 安装，再 `adb tcpip 5555` + `adb connect <手机IP>:5555`，之后的启动和助手走无线；切换失败自动回退 USB，之后无线保持连接）、`-ApkPath <本地APK>`、`-AdbPath <adb.exe>`、`-Port <端口>`。

| 退出码 | 含义与动作 |
|---|---|
| 0 | 已安装、启动并运行内置 Shizuku 助手。把最后摘要和 `EXIT=0` 贴给用户，再请用户在「家长控制 → 状态检查」确认各项（防卸载见第 4 节，验收见第 5 节）。 |
| 2 | 参数或本机环境错误（例如找不到 adb 且自动下载失败）。按报错修参数 / 路径后重跑一次。 |
| 10 | 多台设备。把安装器打印的候选列给用户选择，用 `-Serial` 指定后重跑；不要猜。 |
| 11 | 手机上等「允许 USB 调试」。让用户在弹窗勾选「始终允许」→ 允许；没弹窗就重新插拔数据线或重开 USB 调试，再原命令重跑一次。 |
| 20 | 没有可用的手机连接。确认数据线能传数据、手机已解锁并连着电脑、USB 调试已开；`-Wireless` 切换失败后安装器会自动回退 USB，仍失败按第 1 节检查。 |
| 21 | 设备不是手机 / 平板（例如认成电视），或 Android 低于 7.0（没有内置助手，Android 5/6 请改走 3.1–3.12 手动兜底）。停止并贴输出。 |
| 22 | 系统拦截 ADB 权限操作（`SecurityException`）。OPPO / realme / OnePlus 在开发者选项打开「禁止权限监控」并重开 USB 调试；小米系检查「USB 安装」「USB 调试（安全设置）」。应用已装好，处理后原命令重跑（原地覆盖，不清数据）。 |
| 30 | 安装失败（超时、签名冲突、`INSTALL_FAILED_USER_RESTRICTED` 等）。不要自动卸载；按第 2 节的失败处理，把原始输出和日志路径交给用户。 |
| 40 | 已安装，但启动应用或内置 Shizuku 助手没有成功（例如没看到 `Shizuku is running`）。把原始输出和日志路径交给用户；可让用户在手机上打开一次 PlanYourTV 后重跑，仍失败按 3.1–3.12 手动兜底，不要报成功。 |

macOS / Linux，或安装器失败 / Android 5/6 时，继续下面的手动步骤（1–6 节）。

执行口径（手动步骤 / 安装器之后同样适用）：

- 手机 / 平板版优先用 **USB 数据线 + USB 调试**连接（最稳）；也可以先用 USB 执行 `adb tcpip 5555`，再 `adb connect <手机IP>:5555` 走无线 5555（不需要 Android 11+ 的配对码无线调试；配对码只作为没有 USB 条件时的最后兜底）。手机与电脑需在同一 Wi-Fi。
- **首次安装后第一件事是启动内置 Shizuku 助手**（3.0，一条命令，Windows / macOS / Linux 相同）；Android 7+ 必须走这条路径，应用会自动开启手机版需要的权限和已适配能力，并按兼容数据应用导航模式、尝试固定静态 IP、做一次有界的防卸载尝试（账号冲突只记录并停止，不删除账号）。**AI 不需要逐项探测权限**，不要一上来逐条跑 `pm grant` / `appops set`；3.1–3.12 只在助手不可用、旧版 APK、Android 5/6 或状态页报告红行时作为手动兜底。每条 ADB 命令相互独立，一条失败不要影响后面的命令。
- **手机 / 平板版的「防卸载」必须取得 Device Owner（完整防护）**（第 4 节）；只拿到配置文件所有者（基础防护）或未开启不算完成。TV 版本的 Device Owner 不是必须的，很多电视获取不到。
- 默认桌面是**尽力而为，不是必须**：设不上时由桌面守护（无障碍）接管即可；状态页显示「由桌面守护接管」也算通过。
- 正常情况下以应用「状态检查」/ 内置 Shizuku 结果为准，**AI 不需要逐项跑回读探测命令**；只有助手失败、Android 5/6、旧版 APK 或用户报告某行未开启时，才回读并按 3.1–3.12 处理。ADB 做不到的，明确让用户在系统设置里手动开启，并请用户确认。**不允许假装成功。**
- 「防卸载」的自动尝试遇到账号冲突会停止，需要用户自己处理账号后再在应用里重试；其余项目都不需要用户退出任何账号。
- 不 root，不卸载 / 停用系统应用，不删除用户数据；不要用 `pm disable-user` / `pm disable` 去关系统包。自启动、允许后台弹框已废弃，不需要开启或检查；不要为此额外打开相关设置页。

### 1. 准备 ADB 连接（USB 优先）

1. 打开开发者选项：设置 → 关于手机 → 连续点击「版本号」7 次。小米 / Redmi / POCO 点「OS 版本」，OPPO / realme / OnePlus 点「版本号」，vivo / iQOO 点「软件版本号」，荣耀、联想点「版本号」。**vivo / iQOO 必须真正开启开发者选项**（即使 vivo 可以单独开启 USB 调试；状态检查会读取 `vivo_development_show`，为 1 才算开启）：开启后可用 `adb shell settings get global vivo_development_show` 回读。
2. 打开 USB 调试：设置 → 系统 → 开发者选项 → 打开「USB 调试」。小米 / Redmi / POCO 还要打开「USB 安装」和「USB 调试（安全设置）」；vivo / iQOO 部分机型还要打开「USB 调试（安全设置）」；OPPO / realme / OnePlus（ColorOS / OxygenOS）必须打开「禁止权限监控」——开关名就是这几个字，打开它等于关闭权限监控——然后把「USB 调试」关掉再打开一次。找不到这个开关时，在设置里搜索「权限监控」。不打开的话，第 3 节的大部分授权命令会被系统直接拒绝。
3. 用数据线连接电脑；手机弹出「允许 USB 调试吗？」时勾选「始终允许」并允许。没有弹窗就重新插拔数据线，或把 USB 用途改为「文件传输 / MTP」，不要猜。
4. 电脑没有 `adb` 时：原生安装器 / 手机脚本会复用已有 `adb`（PATH / `%LOCALAPPDATA%\PlanYourTV\platform-tools` / `~/.cache/planyourtv/platform-tools`）或已下载的缓存，仅在全部不存在时自动下载一次 Google 官方 platform-tools；手动兜底时也可先安装（macOS `brew install android-platform-tools`；Linux 用系统包管理器安装 `adb` / `android-tools`）。
5. 确认设备和系统版本：

```bash
adb devices -l
adb shell getprop ro.product.manufacturer
adb shell getprop ro.product.model
adb shell getprop ro.build.version.sdk
```

列表里只应有一台设备；多台时后续命令都加 `-s <serial>`。`sdk` 必须是 21 或更高（Android 5.0+），低于 21 停止安装。确认 `ro.product.model` 是手机 / 平板，不是电视。内置 ADB 助手和 Device Owner 自动获取要求 Android 7.0+（API 24）；Android 5/6 只能走 3.1–3.12 的手工 ADB 兜底。
6. **可选：无线 5555（不是 Android 11+ 配对码无线调试）**。先保持 USB 连接并完成授权，再执行：

```bash
adb shell ip -4 addr show wlan0 | grep 'inet '   # 读取手机 Wi-Fi IP
adb tcpip 5555
adb connect <手机IP>:5555
adb devices
```

手机和电脑必须在同一 Wi-Fi；`adb tcpip 5555` 之后可以拔掉 USB。重启手机、撤销 USB 调试授权或 ROM 关闭 ADB 后，需要再插 USB 执行一次 `adb tcpip 5555`。后续命令遇到同时存在 USB 和 `IP:5555` 两个设备时必须用 `-s <serial>` 指定一个。Android 11+ 的「无线调试 + 配对码」只作为完全没有 USB 条件时的最后兜底，不优先使用。

### 2. 下载并安装 phone APK

先按 `version.txt` 确定版本，再下载同版本的 `planyourtv-phone.apk`。来源顺序和电视一致：Gitee 优先，官网备用，最后 GitHub。官网可能因部署延迟落后，版本不一致时不要安装官网旧包。

```bash
VERSION=$(curl -fsSL https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt | tr -d '\r\n')
curl -fL -o planyourtv-phone.apk "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/planyourtv-phone.apk"
```

Gitee 下载失败时，把 URL 换成 `https://planyourtv.me/download/planyourtv-phone.apk`；仍失败再用 `https://github.com/heimi51168/planyourtv/releases/latest/download/planyourtv-phone.apk`。下载后核对同一版本的 `SHA256SUMS`（Gitee Release 或官网下载目录）：

```bash
curl -fL -O "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/SHA256SUMS"
sha256sum -c SHA256SUMS --ignore-missing
```

安装（优先用 `push` + `pm install -i`；流式 `adb install -i` 在部分 ColorOS 机型上首次安装的安装来源会一直是 `-1`）：

```bash
adb push planyourtv-phone.apk /data/local/tmp/planyourtv-phone.apk
adb shell pm install -r -i com.planyourtv.phone /data/local/tmp/planyourtv-phone.apk
adb shell rm -f /data/local/tmp/planyourtv-phone.apk
```

安装后核对包名、版本和安装来源：

```bash
adb shell dumpsys package com.planyourtv.phone | grep -E "versionName|versionCode|appId=|installerPackageUid=|installerPackageName="
```

`versionName` 应与 `VERSION` 去掉开头的 `v` 后一致。安装来源看 `installerPackageUid` 是否等于 `appId`（相等即来源是 PlanYourTV 自己）；**不要用 `installerPackageName` 字符串判定**：OPPO / realme / OnePlus（ColorOS 14 / 16 实测）会把任何来源都显示成 `pc`（`-i com.android.shell` 也一样），只有 `installerPackageUid` 是真实值。若 `installerPackageUid` 是 `-1` 或 `null`，把上面的 `pm install -r -i` 再执行一次（原地覆盖，不清数据）后回读；仍是 `-1` 就提醒用户装好后先在控制中心手动更新一次。版本不一致说明下载到了旧文件或缓存，停下来重新下载，不要继续，也不要假装成功。

`-i com.planyourtv.phone` 把安装来源标记为 PlanYourTV 自己。Android 只允许来源是应用自己的安装静默自更新（Android 12+），省略它会让应用内的第一次自动升级失效，需要用户手动更新一次后才恢复。如果本机 adb 报不认识 `-i`，去掉 `-i` 重试，并提醒用户装好后先在控制中心手动更新一次。

- `INSTALL_FAILED_USER_RESTRICTED`：小米系机型通常是没有打开「USB 安装」或「USB 调试（安全设置）」。让用户打开后重试一次；仍失败就停止并贴出输出。
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 或签名不一致：说明设备上已有不同签名的同包名应用。**不要自动卸载**（会清掉应用数据）；把输出交给用户，用户明确同意丢弃数据后才能 `adb uninstall com.planyourtv.phone` 再重装。
- 包名不是 `com.planyourtv.phone`：立即停止，说明下载到的是别的 APK（例如电视版或家长端），不要安装。

### 3. 启动内置 Shizuku 助手自动应用权限

Android 7+ 必须优先且默认使用内置 Shizuku 助手（3.0）：它已内置匹配当前设备的权限处理，**AI 不需要逐项探测权限**。安装后先打开应用并等待 5–10 秒，让应用把助手脚本准备好，再执行 3.0 的一条命令；应用会自动应用权限 / 导航 / 静态 IP，并做一次有界防卸载尝试。页面里的「防卸载」需要账号授权，单独放在第 4 节。3.1–3.12 只在助手不可用、旧版 APK、Android 5/6 或状态页报告红行时作为手动兜底。**默认桌面是尽力而为；自启动和允许后台弹框已废弃，不再检查。**

#### 3.0 启动内置 Shizuku / ADB 助手（Android 7+ 必须，一条命令）

手机 / 平板版 APK 内置了一次性权限助手（应用里叫「内置 ADB 助手」）。首次安装后先启动应用、等 5–10 秒（应用会把内置 Shizuku 脚本放到自己的外部目录），再执行下面这一条命令；Windows、macOS、Linux 的写法完全相同。**Windows 原生安装器已经包含下面三步，用安装器时不需要再手动执行**；只有 macOS / Linux 手动安装，或安装器报退出码 40 时才跑。

```bash
adb shell am start -n com.planyourtv.phone/app.orchard.tv.MainActivity
sleep 5
adb shell sh /sdcard/Android/data/com.planyourtv.phone/files/shizuku/start.sh
```

- 输出 `Payload missing` 或 `No such file`：这个安装包不带内置助手，或应用还没启动过。确认已执行上面的启动命令并等待 5 秒后重试；仍然没有就按 3.1–3.12 逐项用 ADB 授权（旧版兜底）。
- 输出「Shizuku is running; the app is applying permissions and the owner attempt.」：助手已启动。应用会按手机型号/系统自动执行 Shizuku layer 1 权限：电池白名单、通知权限（Android 13+）、使用情况、悬浮窗、安装未知应用、麦克风、位置、蓝牙、`WRITE_SECURE_SETTINGS`、`WRITE_SETTINGS`、后台运行、`ACCESS_RESTRICTED_SETTINGS`、无障碍、通知监听，并按兼容数据切换导航三键、尝试把默认桌面设为 PlanYourTV（尽力而为）、在 Android 11+ 且已连 Wi-Fi 时把当前 Wi-Fi 固定为静态 IP（低版本或无 Wi-Fi 会跳过，不算失败），最后做一次有界的防卸载尝试。等待 5–10 秒后请用户打开「状态检查」确认即可；**正常不需要逐项回读 / 探测**。
- 助手提交后以应用「状态检查」为准；只有助手失败或用户报告仍有红行时，才执行对应小节回读与人工 / ADB 步骤。
- 内置助手不可用时，本节 3.1–3.12 作为逐项兜底（Android 5/6 必须走兜底）；不要因为命令成功就跳过与用户确认。
- **Android 7.0 以下（SDK 21–23）**：内置助手和 Device Owner 自动获取不可用，直接走 3.1–3.12 的 ADB 授权；Device Owner 需要用户自行处理账号后由电脑 ADB 设置（见第 4 节）。

**vivo / iQOO 额外前提：** 必须已开启开发者选项（`vivo_development_show=1`）和 USB 调试；vivo 可以单独开启 USB 调试，但状态检查和助手都要求开发者选项开启。

**OPPO / realme / OnePlus 额外前提：** 如果 `pm grant`、`appops set` 或 `settings put secure` 返回 `SecurityException`、`does not have android.permission...`、`uid 2000 does not have ...`（实测 OnePlus 9 / ColorOS 14 未设置时所有授权命令都被拒绝），或写入后回读仍是旧值，通常是用户没有打开开发者选项里的「禁止权限监控」，或打开后没有重新开关 USB 调试。让用户打开「禁止权限监控」（打开 = 关闭权限监控），把 USB 调试关掉再打开，重新插线并在「允许 USB 调试吗？」上点允许，然后重跑本节；仍失败就按 3.2–3.11 各自的手动路径让用户逐项开启，不要跳过，也不要报成功。

#### 3.1 默认桌面（尽力而为）

默认桌面是**尽力而为，不是必须**：设不上时由桌面守护（无障碍）接管即可。先试：

```bash
adb shell cmd package set-home-activity com.planyourtv.phone/app.orchard.tv.MainActivity
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

`resolve-activity` 的最后一行应以 `com.planyourtv.phone/` 开头。`set-home-activity` 被系统拒绝时，再试 Android 10+ 的角色接口：

```bash
adb shell cmd role add-role-holder --user 0 android.app.role.HOME com.planyourtv.phone
```

两个命令都失败时，让用户手动设置：设置 → 应用 → 默认应用 → 主屏幕 → 选择「PlanYourTV」。荣耀 MagicOS 的部分机型会同时拒绝这两个命令，这是已知情况，转手动或设备所有者路径即可。**不要停用或卸载系统自带桌面。** 如果两条命令都被拒绝，但「桌面守护（无障碍）」已经运行，状态页「默认桌面」会显示「由桌面守护接管」，这也是通过状态；仍建议手动把默认桌面设为 PlanYourTV。拿到 Device Owner 后应用也可能自动把本应用固定为默认桌面。

#### 3.2 桌面守护（无障碍）

只追加本应用的服务，**绝不覆盖其他无障碍服务**：

```bash
GUARD="com.planyourtv.phone/app.orchard.tv.guard.HomeGuardService"
CURRENT=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
case "$CURRENT" in
  *"$GUARD"*) ;;
  ""|null) adb shell settings put secure enabled_accessibility_services "$GUARD" ;;
  *) adb shell settings put secure enabled_accessibility_services "'$CURRENT:$GUARD'" ;;
esac
adb shell settings put secure accessibility_enabled 1
```

立即回读，确认服务还在列表里，并且系统真的已绑定：

```bash
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep -i -E 'PlanYourTV|HomeGuardService'
```

回读列表里没有 `HomeGuardService`，或 `dumpsys accessibility` 里没有已绑定记录，就是没有生效。部分系统还要用户在无障碍页面再确认一次；让用户打开设置 → 无障碍 → 已安装的服务 → 「PlanYourTV 桌面守护」开启。另一款家长控制类 App 可能周期性重写无障碍设置（实测存在）；发现被抹掉时先停用冲突应用，再重试，不要循环硬写。

PlanYourTV 只声明一个无障碍服务（桌面守护）：键盘 Esc 当返回也由同一个服务处理，不存在也不需要开启第二个无障碍服务。

#### 3.3 虚拟按键导航

先读当前状态，再按品牌切换为「屏幕内三键导航」：

```bash
# 小米 / Redmi / POCO（MIUI / HyperOS）：实际开关在 Global
adb shell settings put global force_fsg_nav_bar 0
adb shell settings get global force_fsg_nav_bar          # 0 = 三键

# 荣耀 / 华为：ADB 写 settings 会被系统改回，必须切 overlay
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton
# Android 10 及更早的旧语法（上一条不生效时再试）：
adb shell cmd overlay enable-exclusive --category com.android.internal.navigation_bar_mode com.android.internal.systemui.navbar.threebutton
adb shell cmd overlay list | grep navbar.threebutton     # [x] = 已启用
# overlay 不可用时的厂商键回退（系统会同步为 secure_gesture_navigation 0）：
adb shell settings put secure secure_gesture_navigation 0

# vivo / iQOO：输出不是 null 表示有旧键 navigation_gesture_on，写旧键；否则写 AOSP 键
LEGACY=$(adb shell settings get secure navigation_gesture_on | tr -d '\r')
if [ "$LEGACY" != "null" ] && [ -n "$LEGACY" ]; then
  adb shell settings put secure navigation_gesture_on 0
else
  adb shell settings put secure navigation_mode 0
fi

# 其他品牌（Lenovo 等）
adb shell settings put secure navigation_mode 0
```

回读 `settings get secure navigation_mode`：`0` 是三键，`1` / `2` 分别是双键 / 手势；荣耀 / 华为实测 `201` / `202` 为三键，`105` / `106` 为手势。写入后仍不是三键时，明确告诉用户 ADB 切换未生效，并给出手动路径：

| 品牌 | 手动路径 |
|---|---|
| 小米 / Redmi / POCO | 设置 → 桌面 → 系统导航方式 → 经典导航键 |
| 荣耀 / 华为 | 设置 → 系统和更新 → 系统导航方式 → 屏幕内三键导航 |
| vivo / iQOO | 设置 → 系统导航 → 导航方式 → 三键导航 |
| 其他 | 设置 → 系统 → 系统导航方式（或「手势与导航」）→ 三键导航 |

用户手动改完后，再打开「状态检查 → 虚拟按键导航」复查。**手势导航未切换成功时不能报成功**。

#### 3.4 待机后自动回来（通知使用权）

```bash
LISTENER="com.planyourtv.phone/app.orchard.tv.guard.RevivalListener"
adb shell cmd notification allow_listener "$LISTENER" 2>/dev/null || true
CURRENT=$(adb shell settings get secure enabled_notification_listeners | tr -d '\r')
case "$CURRENT" in
  *"$LISTENER"*) ;;
  ""|null) adb shell settings put secure enabled_notification_listeners "$LISTENER" ;;
  *) adb shell settings put secure enabled_notification_listeners "'$CURRENT:$LISTENER'" ;;
esac
adb shell settings get secure enabled_notification_listeners
```

Android 6 / 7 没有 `cmd notification` 时，忽略该命令的失败，只写 secure setting。写入后回读必须包含 `RevivalListener`；不包含就让用户手动开启：设置 → 应用 → 特殊应用权限 → 通知使用权 → 「PlanYourTV 桌面守护」→ 允许。注意「通知使用权」不是「通知权限」，两个都要开。

#### 3.5 通知权限

Android 13（SDK 33）及以上才需要运行时通知权限：

```bash
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$SDK" -ge 33 ]; then
  adb shell pm grant com.planyourtv.phone android.permission.POST_NOTIFICATIONS
fi
adb shell dumpsys package com.planyourtv.phone | grep POST_NOTIFICATIONS
```

回读应看到 `granted=true`。授予失败或系统拒绝时，让用户手动开启：设置 → 应用 → PlanYourTV → 通知 → 允许通知。Android 12 及以下一般无需此步。

#### 3.6 后台服务

启动应用，让前台守护服务起来，然后回读服务状态：

```bash
adb shell am start -W -n com.planyourtv.phone/app.orchard.tv.MainActivity
sleep 3
adb shell dumpsys activity services com.planyourtv.phone | grep -i GuardForegroundService
```

回读必须能看到 `GuardForegroundService`。看不到时，让用户打开应用进入「家长控制 → 状态检查 → 后台服务」，点击这一行重新启动；或退出应用重新打开。不要用 `force-stop` 把应用杀掉再反复重试。

#### 3.7 电池优化

```bash
adb shell cmd deviceidle whitelist +com.planyourtv.phone
adb shell cmd deviceidle whitelist | grep com.planyourtv.phone
```

回读能看到 `com.planyourtv.phone` 才算加入白名单。状态检查的「电池优化」应显示「不受限制」。写入失败时按品牌让用户手动设置（不同系统版本名称可能不同）：

| 品牌 | 手动路径 |
|---|---|
| 小米 / Redmi / POCO | 设置 → 应用设置 → 应用管理 → PlanYourTV → 省电策略 → 无限制；或 设置 → 电池 → 应用耗电管理 → 无限制 |
| OPPO / realme / OnePlus | 设置 → 电池 → 应用耗电管理 → PlanYourTV → 允许后台活动 / 不优化 |
| vivo / iQOO | 设置 → 电池 → 后台耗电管理 → PlanYourTV → 允许后台高耗电 |
| 荣耀 Honor | 设置 → 电池 → 应用耗电管理 → PlanYourTV → 允许后台活动；同时在「应用启动管理」里允许后台活动 |
| 联想 Lenovo / 其他 | 设置 → 电池 → 电池优化 → PlanYourTV → 不优化 / 不受限制 |

#### 3.8 超级省电（不阻塞安装）

手机状态检查页当前不显示「超级省电」行；拿到 Device Owner 后应用会自动移除快捷设置里的超级省电磁贴并防止加回。不要让 AI 用 ADB 停用 `com.oplus.battery`、`com.bbk.SuperPowerSave` 等系统包；用户如果仍能从系统设置打开超级省电，请用户手动 设置 → 电池 → 超级省电 / 省电模式 → 关闭即可，不作为安装失败。

#### 3.9 使用情况访问

```bash
adb shell appops set com.planyourtv.phone GET_USAGE_STATS allow
adb shell appops get com.planyourtv.phone GET_USAGE_STATS
```

回读应为 `GET_USAGE_STATS: allow`。失败时让用户手动开启：设置 → 应用 → 特殊应用权限 → 使用情况访问 → PlanYourTV → 允许。

#### 3.10 悬浮窗（倒计时）

```bash
adb shell appops set com.planyourtv.phone SYSTEM_ALERT_WINDOW allow
adb shell appops get com.planyourtv.phone SYSTEM_ALERT_WINDOW
```

回读应为 `SYSTEM_ALERT_WINDOW: allow`。失败时让用户手动开启：设置 → 应用 → 特殊应用权限 → 显示在其他应用上层 → PlanYourTV → 允许。

#### 3.11 其余安装时需要授予的权限（完整兜底）

以下权限由内置助手（3.0 的 Shizuku layer 1）自动授予；只有助手不可用或某项回读未通过时才逐条补。每条独立执行，失败只记录该项：

```bash
adb shell pm grant com.planyourtv.phone android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant com.planyourtv.phone android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.planyourtv.phone android.permission.RECORD_AUDIO
adb shell pm grant com.planyourtv.phone android.permission.BLUETOOTH_CONNECT
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$SDK" -ge 33 ]; then
  adb shell pm grant com.planyourtv.phone android.permission.POST_NOTIFICATIONS
fi
adb shell appops set com.planyourtv.phone REQUEST_INSTALL_PACKAGES allow
adb shell appops set com.planyourtv.phone WRITE_SETTINGS allow
adb shell appops set com.planyourtv.phone RUN_IN_BACKGROUND allow
adb shell appops set com.planyourtv.phone RUN_ANY_IN_BACKGROUND allow
adb shell appops set com.planyourtv.phone ACCESS_RESTRICTED_SETTINGS allow
adb shell appops set com.planyourtv.phone POST_NOTIFICATION allow
adb shell pm grant com.planyourtv.phone com.android.permission.GET_INSTALLED_APPS
```

用途：

| 权限 | 用途 |
|---|---|
| `WRITE_SECURE_SETTINGS` | 部分 ROM 强制停止应用后恢复守护 |
| `ACCESS_FINE_LOCATION` | 读取 Wi-Fi 名称用于显示 |
| `RECORD_AUDIO` | 英语朗读录音（状态检查「麦克风权限」也计入） |
| `BLUETOOTH_CONNECT` | 快捷设置磁贴读取蓝牙状态（Android 12+） |
| `POST_NOTIFICATIONS` | Android 13+ 通知权限（见 3.5；这里列出以便一次性补齐） |
| `REQUEST_INSTALL_PACKAGES` | 应用内更新和安装优小贝果园（状态检查「允许安装应用」） |
| `WRITE_SETTINGS` | 亮度调节等系统设置写入 |
| `RUN_IN_BACKGROUND` / `RUN_ANY_IN_BACKGROUND` | 后台运行（自启动设置页已废弃，不需要再开自启动开关） |
| `ACCESS_RESTRICTED_SETTINGS` | Android 13+ 可选：侧载应用启用无障碍 |
| `POST_NOTIFICATION` | Android 13+ 可选：辅助通知权限状态 |
| `com.android.permission.GET_INSTALLED_APPS` | 部分 ROM 可选权限 |

执行后同样要回读：

```bash
adb shell dumpsys package com.planyourtv.phone | grep -E "WRITE_SECURE_SETTINGS|ACCESS_FINE_LOCATION|RECORD_AUDIO|BLUETOOTH_CONNECT|POST_NOTIFICATIONS"
for op in REQUEST_INSTALL_PACKAGES WRITE_SETTINGS RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND ACCESS_RESTRICTED_SETTINGS POST_NOTIFICATION; do
  adb shell appops get com.planyourtv.phone "$op"
done
```

失败时记录并告诉用户影响，不要静默跳过。

**静态 IP（不是权限）**：内置助手在 Android 11（SDK 30）及以上且已连接 Wi-Fi 时，会把当前 Wi-Fi 固定为静态 IPv4（复用当前地址、网关和 DNS），避免重连/重启后 IP 变化；低于 Android 11 或没有连接 Wi-Fi 时会跳过，不算失败。没有可直接手工执行的 ADB 命令。

#### 3.12 联想平板：插键盘不自动进 ZUI 电脑模式（仅 Lenovo，安装时一次）

仅当 `ro.product.manufacturer` 或 `ro.product.brand` 是 `lenovo`，并且 `settings get system enter_work_mode_from_keyboard` 有返回值时执行。联想 ZUI 平板（真机验证：Lenovo TB350FU / ZUI 16）插入 USB 键盘会自动切到「电脑模式」，PlanYourTV 会被挤到后台。**这是手机 / 平板版安装流程的固定步骤，随安装执行；只关闭“插键盘自动切换”，不改变电脑模式本身，用户之后仍可在系统设置里改回。**

```bash
adb shell settings get system enter_work_mode_from_keyboard
# 返回 1 或任何不是 0 的值时改为 0：
adb shell settings put system enter_work_mode_from_keyboard 0
adb shell settings get system enter_work_mode_from_keyboard   # 必须是 0
```

`zui_pc_mode` **不是功能开关，而是“当前是否在电脑模式”的状态**；只在当前为 1 时退出，**绝不能写 1**（写 1 会立即进入电脑模式）：

```bash
adb shell settings get system zui_pc_mode
# 仅当返回 1 时执行：
adb shell settings put system zui_pc_mode 0
adb shell settings get system zui_pc_mode                     # 必须是 0
```

- 回读不是 0：不要报成功；让用户打开 **设置 → 电脑模式 → 连接键盘时的系统模式 → 普通模式**，再回读一次。
- 这是一次性设置，重启后保持；恢复出厂或系统更新后重跑本节。
- 只写这两个 setting，**不要禁用 `com.zui.desktoplauncher` 或任何系统应用**。
- 其他品牌不执行；没有 `enter_work_mode_from_keyboard` 的联想机型跳过（`settings get` 返回 `null`）。
- 如果使用仓库里的 `tools/install_phone.sh`，`install` / `repair` 会自动完成这一步。

### 4. 防卸载：手机 / 平板版必须取得 Device Owner（完整防护）

**手机 / 平板版必须开启防卸载，核心是取得 Device Owner（完整防护）。** 只有配置文件所有者（基础防护）或未开启都不算完成。TV 版本的 Device Owner 不是必须的（很多电视获取不到）；TV 侧见「手动兜底」第 5 节的「防卸载」小节。内置 ADB 助手会在手机版做一次有界自动尝试（第 3.0 节）；遇到账号冲突会立即停止并在页面列出占用应用，不会自动删除账号。**它是本文唯一需要用户处理账号冲突的步骤；其他状态项都不需要动账号。**

**首选：查看自动尝试结果，必要时在应用里显式重试。** 不需要助手执行任何 dpm / 账号命令：

1. 用户打开「家长控制 → 状态检查 → 桌面与重启 → 防卸载」。
2. 若自动尝试未成功，点页面里的 **「获取权限」** 大按钮。应用会自动暂停自己的保活账号、检查账号冲突，并按系统允许的顺序尝试设备所有者（优先）等；遇到账号冲突会列出占用账号的应用。
3. 如果提示账号冲突，页面会列出「占用账号的应用」。请用户自己在系统账号页退出 / 删除账号，或在页面里卸载对应应用；共享账号（例如抖音 `aweme`）可点「打开应用」在原应用内退出登录。**不要由助手代删账号，也不要循环重试。** 用户处理完账号后，可让用户再点应用内「获取权限」，或由 AI 重新执行 3.0 的 `start.sh`（或下面的 START 命令）重试一次，再用 `adb shell dpm list-owners` 回读。账号冲突已全部处理完、再次尝试仍然无法取得 Device Owner 时，告诉用户需要**恢复出厂设置**（会清空个人数据，先让用户确认并由用户自行操作，不要由 AI 代做；恢复前提醒备份）；个别机型恢复出厂设置后仍然无法取得 Device Owner，此时停止并如实说明该机型不支持，不要循环重试或谎报成功。
4. 成功后页面显示「完整防护」，`adb shell dpm list-owners` 应显示本应用为 Device Owner。底部「卸载」会先退出防护再打开系统卸载页。

账号冲突处理完后的重试命令（内置助手已启动时）：

```bash
adb shell sh /sdcard/Android/data/com.planyourtv.phone/files/shizuku/start.sh
# 或直接启动一次性 owner 服务：
adb shell am start-foreground-service -n com.planyourtv.phone/app.orchard.tv.ownerbridge.OwnerProvisioningService -a app.orchard.tv.ownerbridge.action.START --ez auto true
```

「系统账号」走品牌兼容层（`phone-vendors/` 目录中的厂商账号中心）；品牌入口不可用时会直接打开系统设置，不会跳到错误的「普通用户账号」页。「普通用户账号」只接受真正的账号列表页，否则同样打开系统设置。

只有在**没有内置助手**、或用户明确要求助手代做时，才使用下面的 ADB 兜底；步骤与「手动兜底：第 1–12 步」第 5 节的「防卸载」小节一致：

1. 先检查账号：

```bash
adb shell dumpsys account | grep -E "Accounts: [0-9]+"
```

输出必须是 `Accounts: 0`。只要还有账号，**立即停止**：不要执行设置命令，不要替用户删除或退出账号，也不要反复重试。把输出交给用户，说明必须由用户本人到系统设置里退出或删除所有账号（包括本应用可能留下的「保活账号」）；等用户处理完，并且**用户再次明确要求重试**后，才重新检查并继续。

2. 检查是否已有其他所有者：

```bash
adb shell dpm list-owners
```

已经有其他设备所有者 / 配置文件所有者时停止，不要抢占，交给用户决定。

3. 设置设备所有者（必须）：

```bash
adb shell dpm set-device-owner --user 0 com.planyourtv.phone/app.orchard.tv.owner.OwnerAdminReceiver
```

**不要用 `dpm set-profile-owner` 代替 Device Owner**；手机端以 Device Owner（完整防护）为必须。

账号冲突的错误（`... already some accounts on the device`）必须停下来让用户处理，不要删账号、不要循环重试、不要改跑另一条命令。用户处理完账号并再次明确要求重试后仍无法取得 Device Owner 的，按上面第 3 步处理：告知用户恢复出厂设置（由用户操作）；恢复出厂后仍失败则停止并如实说明个别机型不支持，不要谎报成功。

4. 回读 `adb shell dpm list-owners`，再让用户打开「家长控制 → 防卸载」核对显示「完整防护」；如果显示「基础防护」或未开启，不算通过。两边不一致时贴原始输出，不要谎报成功。

### 5. 验收（不需要逐项探测权限）

Android 7+ 内置 Shizuku 助手会自动应用权限、导航和静态 IP，**AI 不需要逐项跑 `pm grant` / `appops` 或回读探测**。完成安装 + 3.0 助手输出成功后，只需：

1. 确认安装版本 / 安装来源（唯一必要回读）：

```bash
adb shell dumpsys package com.planyourtv.phone | grep -E "versionName|versionCode|appId=|installerPackageUid="
```

`versionName` 与版本号一致、`installerPackageUid` 等于 `appId` 即通过；不要用 ColorOS 上显示为 `pc` 的 `installerPackageName` 判定（见第 2 节）。

2. 请用户打开应用「家长控制 → 状态检查」看一眼：防卸载是否「完整防护」（Device Owner）、桌面守护 / 虚拟按键导航 / 权限行是否开启；全部正常即可结束。
3. 联想平板额外确认 `enter_work_mode_from_keyboard=0`（内置 Shizuku 不覆盖该项；仓库 `install_phone.sh` 会自动设置），并请用户插一次 USB 键盘确认仍停留在 PlanYourTV：
   `adb shell settings get system enter_work_mode_from_keyboard`

**仅当助手失败、Android 5/6、旧版 APK 或用户报告某行未开启时**，才运行下面的只读回读排查并走对应 3.x 手动兜底（不要平时逐项探测）：

```bash
adb shell settings get secure enabled_accessibility_services
adb shell settings get secure enabled_notification_listeners
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell dumpsys activity services com.planyourtv.phone | grep -i GuardForegroundService
adb shell appops get com.planyourtv.phone GET_USAGE_STATS
adb shell appops get com.planyourtv.phone SYSTEM_ALERT_WINDOW
adb shell appops get com.planyourtv.phone REQUEST_INSTALL_PACKAGES
adb shell appops get com.planyourtv.phone WRITE_SETTINGS
adb shell cmd deviceidle whitelist | grep com.planyourtv.phone
adb shell dumpsys package com.planyourtv.phone | grep -E "WRITE_SECURE_SETTINGS|ACCESS_FINE_LOCATION|RECORD_AUDIO|BLUETOOTH_CONNECT|POST_NOTIFICATIONS"
adb shell settings get secure navigation_mode
adb shell dpm list-owners
```

vivo / iQOO 额外回读（排障时）：`adb shell settings get global vivo_development_show` 必须是 1。联想平板再额外回读 `adb shell settings get system zui_pc_mode`（应为 0；出现 1 先让用户退出）。

状态检查参考：

| 状态检查行 | 通过标准 |
|---|---|
| 防卸载 | 应用显示「完整防护」（Device Owner）；未开启或只有「基础防护」（配置文件所有者）不算通过（账号冲突处理后仍失败见第 4 节恢复出厂设置） |
| 默认桌面 | 「已设为默认」或「由桌面守护接管」均可；设不上不阻断（尽力而为） |
| 桌面守护（无障碍） | 「运行中」 |
| 虚拟按键导航 | 「已开启」 |
| 待机后自动回来 | 「已开启」 |
| 通知权限 | 「已开启」 |
| 后台服务 | 「运行中」 |
| 电池优化 | 「不受限制」 |
| 使用情况访问 | 「已开启」 |
| 悬浮窗（倒计时） | 「已开启」 |
| 允许安装应用 | 「已开启」 |
| 麦克风权限 | 「已开启」 |

自启动和允许后台弹框已废弃，不需要检查。超级省电当前不在手机状态检查页显示，不阻塞安装；如系统仍能手动开启超级省电，请用户关闭即可。

任何一行不达标，就按对应小节的手动路径处理。正常情况以助手输出 + 用户确认状态检查为准；没有成功输出、用户也未确认时，不要说「安装成功」。

### 6. 失败处理和禁止事项

- **失败先停下来。** 保留命令、退出码和完整原始输出；同一个错误不要无限重试。
- **不要自动卸载 / 清除数据。** 签名冲突、`INSTALL_FAILED_UPDATE_INCOMPATIBLE` 只能由用户确认后再卸载；`pm clear` 会清掉规则、题库、壁纸和照片，禁止擅自执行。
- **不要删除账号，也不要替用户恢复出厂设置。** 账号冲突只属于「防卸载」，必须由用户自己退出 / 删除账号后再次明确要求重试；手机端 Device Owner 处理完账号仍失败时，由用户自行决定并操作恢复出厂设置（说明会清空数据）；个别机型恢复出厂后仍失败则停止并如实报告。
- **不要用 ADB 禁用系统包。** 超级省电、系统桌面、厂商系统应用都只能让用户手动设置。
- **不要谎报成功。** ADB 写入被系统忽略、无障碍服务被其他应用改写、默认桌面被拒绝（尽力而为，说明可由桌面守护接管）、导航方式没有切到三键、Device Owner 未取得或只有「基础防护」、联想电脑模式回读不是 0，都要如实说明并给手动路径。
- **联想电脑模式不要写 `zui_pc_mode=1`，也不要为它禁用任何系统包。** 该键只是当前状态；写 1 会立即进入电脑模式。
- **未实测品牌不要宣称验证。** 已实测品牌只有小米 / Redmi / POCO、OPPO（含 realme / OnePlus）、vivo（含 iQOO）、荣耀、联想；其他品牌按通用路径和用户手动确认处理。

## 快速路径：原生安装器（优先）

本项目为电脑端提供原生安装器：电视安装器共用同一套退出码和 JSON 发现结果；手机 / 平板版另有 Windows 安装器（`install-phone-windows.bat`，说明见「手机 / 平板版安装（ADB）」开头的「原生安装器」）。它们适合豆包、Claude、Codex 等能执行命令的 Agent，也适合普通用户按提示操作。

| 用户的电脑 | 场景 | 入口 | 同目录必需文件 |
|---|---|---|---|
| Windows 10/11 | 电视 | `install-tv-windows.bat` | `install-tv-windows.ps1` |
| Windows 10/11 | 手机 / 平板 | `install-phone-windows.bat` | `install-phone-windows.ps1` |
| macOS / Linux | 电视 | `install-unix.sh` | `install.sh` |

优先从官网下载；官网打不开时，把下表的基础 URL 换成 GitHub：

| 用途 | 官网基础 URL | GitHub 基础 URL |
|---|---|---|
| Windows | `https://planyourtv.me/tools/windows` | `https://raw.githubusercontent.com/heimi51168/planyourtv/main/tools/windows` |
| macOS / Linux | `https://planyourtv.me/tools` | `https://raw.githubusercontent.com/heimi51168/planyourtv/main/tools` |

两个文件必须放在同一个目录。不要只下载其中一个，也不要把 PowerShell 或 BAT 脚本用 Bash 管道执行。

### Windows 10/11

在 PowerShell 里下载到同一个临时目录。**用户已给 IP 时跳过发现，直接安装**（见上面的「Agent 最快执行协议」）；需要找电视时再做一次只读发现：

```powershell
$dir = Join-Path $env:TEMP "planyourtv-install"
$base = "https://planyourtv.me/tools/windows"
New-Item -ItemType Directory -Force $dir | Out-Null
curl.exe -fL "$base/install-tv-windows.bat" -o "$dir\install-tv-windows.bat"
curl.exe -fL "$base/install-tv-windows.ps1" -o "$dir\install-tv-windows.ps1"
& "$dir\install-tv-windows.bat" -DiscoverOnly -Json -NonInteractive
$LASTEXITCODE
```

stdout 只有一行 JSON，进度和日志在 stderr。不要用 `Out-File` 把两者混在一起。Windows 7/8 不支持；不要在 Windows 上改用 Bash 版。

`usableCount == 1`（即候选里只有一台 `status == "device"`）时直接安装（Agent 运行时加 `-NonInteractive`，让未授权和需要选择时立即返回）：

```powershell
& "$dir\install-tv-windows.bat" -TvIp <IP> -NonInteractive
```

已知 IP 时跳过发现，直接用 `-TvIp <IP>`；人类在自己终端里手敲时可以不加 `-NonInteractive`，这样未授权时安装器最多等 60 秒。多台电视、未授权和失败情况按下面的「发现结果、退出码和选择」处理。安装器默认跳过安装后的 dex 编译（最快），只有用户明确要更顺滑的首启体验才加 `-Compile`。安装器默认开启 Keep ADB；`-NoKeepAdb` 只在用户明确不要时使用。安装器默认保留其他第三方桌面；只有用户明确要求清理时，才加 `-RemoveLaunchers`（会删除对方数据，先确认）。Agent 如果要在安装后自己跑验收，加 `-StayConnected`；否则安装器会断开这次新建的 ADB 连接，需要重新 `adb connect <IP>:5555`。

### macOS / Linux

macOS/Linux 版会复用本机已有 `adb` 或缓存 `~/.cache/planyourtv/platform-tools/adb`（已存在且可用时不会重复下载）；都没有时自动下载一次 Google 官方 platform-tools。下载两个脚本：

```bash
dir=$(mktemp -d)
base=https://planyourtv.me/tools
curl -fsSL "$base/install-unix.sh" -o "$dir/install-unix.sh"
curl -fsSL "$base/install.sh" -o "$dir/install.sh"
chmod +x "$dir/install-unix.sh"
"$dir/install-unix.sh" --discover-only --json --non-interactive
```

stdout 只有 JSON，进度在 stderr。只发现一台电视时直接安装：

```bash
"$dir/install-unix.sh"
```

已知 IP 或多台电视时：

```bash
"$dir/install-unix.sh" --ip <IP>
"$dir/install-unix.sh" --select 2
```

`--select N` 使用发现列表中的第 N 台（从 1 开始）。安装器默认先装 standard；遇到 `INSTALL_FAILED_USER_RESTRICTED`、`INSTALL_FAILED_VERIFICATION_FAILURE` 或明确禁止安装 APK 的固件时，会自动改用 guard 重试。也可以显式指定 guard：`--ip <IP> --flavor guard`。签名不一致、降级、Android 版本过低、存储不足和未知错误不会自动重试。安装器默认开启 Keep ADB；`--no-keep-adb` 只在用户明确不要时使用。安装器默认保留其他第三方桌面；只有用户明确要求清理时，才加 `--remove-launchers`（会删除对方数据，先确认）。Agent 要在安装后自己跑验收时加 `--stay-connected`。

### 发现结果、退出码和选择

`--discover-only --json` / `-DiscoverOnly -Json` 的 stdout 形如：

```json
{"action":"discover","count":1,"usableCount":1,"ignoredCount":0,"candidates":[{"ip":"192.0.2.50","port":5555,"serial":"192.0.2.50:5555","status":"device","model":"MiTV-MFTR0","manufacturer":"Xiaomi","android":"14","sdk":"34","isTv":true}],"ignored":[]}
```

- `usableCount == 1`（候选里只有一台 `status == "device"`）：直接安装，不要问用户选哪台。`count` 是可操作的候选数（`device` / `unauthorized` / `offline` / `pairing-required`），不等于局域网里开放的端口数。
- `usableCount > 1`：把每台的 `model`、`ip`、`android`、`status` 列给用户，等用户选择后再用 `-Select N` / `--select N`，或直接用 `-TvIp` / `--ip`。不要自己猜。
- `status == "unauthorized"`：电视还没允许这台电脑调试。请用户在电视弹窗里选「允许」并勾选「始终允许」，再重跑。
- `status == "offline"`：电视休眠、断网或 ADB 关闭。先按第 2 步检查，不要反复扫描。
- `ignored`（仅新版 Windows 安装器）：连接被拒绝或已失效的端口，`status` 为 `unreachable` / `error`。不要把这些当作电视，也不要用 `-Select` 选它们；它们只是说明网络上还扫到过这些端口。旧版安装器可能仍把这些条目混在 `candidates` 里，按 `status` 过滤即可。

| 退出码 | 含义 | Agent 的动作 |
|---|---|---|
| 0 | 成功（或发现到至少一台电视） | 发现模式读取 JSON；安装模式检查最终摘要和验收输出，不能只看退出码 |
| 2 | 参数或本机环境错误 | 检查 `adb`、路径、参数；修好环境再重跑，不要改电视 |
| 10 | 多台电视，需要用户选择 | 展示候选，等用户选，再 `-Select N` / `--select N` |
| 11 | 电视需要确认 ADB 授权 | 让用户在电视上允许，再重跑 |
| 20 | 找不到电视或连不上 | 检查 ADB 开关、IP、同一局域网；需要无线调试配对时按第 2 步先配对 |
| 30 | 安装失败 | 保留完整输出和日志；见下面的「失败处理」 |
| 40 | 已安装，但权限自动配置或桌面接管验收失败（仅 Windows） | 不能说成功；把摘要和原始输出给用户，按第 8 节排查 |

### 失败处理

1. 先保留完整 stdout、stderr、退出码和 Windows 日志路径（默认在 `%LOCALAPPDATA%\PlanYourTV\logs\`），不要截断或只贴最后一行。
2. 对照上表处理可修复的前置条件（授权、多台选择、网络、ADB 开关），然后重跑一次。不要无限循环；同一个错误重复出现时，停下来把输出交给用户。
3. 如果是安装器自身的问题，并且你有本仓库源码、用户也同意修改脚本，可以定位并修复脚本后重跑；把修改内容和原因告诉用户。没有源码或权限时，停下把退出码和日志交给用户或项目 issue。
4. 电视侧限制（未授权的调试、固件不允许无障碍、网络隔离、随机无线调试端口）不是改脚本就能绕过的。此时如实说明卡点；需要更换 APK、安装其他工具或修改系统设置时，先征求用户同意，不要自行硬闯。

### 验收

两个安装器都会在安装后检查版本、桌面和 Home Guard，并用非零退出码报告失败。Windows 安装器在最终验收时以 `dumpsys accessibility` 判断 Home Guard 是否真正绑定（不再只看进程），会按主页键做返回 PlanYourTV 的复验，最多重试 3 轮；加 `-Compile` 时，编译在最终验收之前完成，验收结果反映电视的最终状态。退出码 40 表示“已安装但桌面接管未通过验收”，必须如实告诉用户，不要把“已安装”说成“已接管”。Agent 仍然必须把安装器最后一段原始输出和退出码贴给用户；需要逐条核对时，按第 8 节重新连接后运行验收命令。没有退出码 0 和验收输出，不能报告成功。

## 手动兜底：第 1–12 步

只有在以下情况才使用下面的手动步骤：

- 用户的电脑不是 Windows 10/11、macOS 或 Linux，原生安装器无法运行；
- 安装器无法下载，或本机已有 adb 和官方 APK；
- 电视只提供无线调试，必须先 `adb pair` 配对——配对完成后再回到原生安装器；
- 原生安装器已经报错，需要按第 8 节补做只读验收或排查。

手动步骤只用于完成同一件事：装官方 APK、启动内置 Shizuku 自动应用权限（Android 5/6 才直接 ADB 授权）、设置桌面，然后验收。

## 1. 准备 adb

先运行：

```bash
adb version
```

有输出就跳到第 2 步。没有 adb 时，从 Google 官方下载 platform-tools：

- Windows（PowerShell）：

```powershell
cd $env:USERPROFILE
curl.exe -fL -o platform-tools.zip https://dl.google.com/android/repository/platform-tools-latest-windows.zip
Expand-Archive -Force platform-tools.zip .
$env:Path = "$env:USERPROFILE\platform-tools;$env:Path"
adb version
```

- macOS：`brew install android-platform-tools`
- Linux：用系统包管理器安装 `adb` 或 `android-tools`

推荐从 Google 的 platform-tools 官方页面下载 adb，或使用系统包管理器。

## 2. 连接电视

电脑和电视连接同一个局域网。把用户提供的电视 IP 记为 `<IP>`：

```bash
adb connect <IP>:5555
adb devices
```

`adb devices` 中这台电视后面必须是 `device`，不能是 `unauthorized` 或 `offline`。

- **`unauthorized`**：电视上弹出了「允许 USB 调试吗？」，请用户选「允许」并勾选「始终允许」，再运行一次 `adb devices`。
- **`failed to connect` / `Connection refused` / 超时**：电视没有打开 ADB，或 IP 不对。请用户按下面的品牌说明打开，再试。
- **只有「无线调试」、没有「USB 调试 / ADB 调试」开关（部分 Android 11+ 电视）**：在电视上打开 开发者选项 → 无线调试 → **使用配对码配对设备**，让用户提供配对码屏幕上的 `IP:端口`、6 位配对码和无线调试主页面的另一组 `IP:端口`，然后运行：
  ```bash
  adb pair <配对屏IP:端口> <配对码>
  adb connect <无线调试主页IP:端口>
  adb devices
  ```
  连上后可以再运行一次 `adb tcpip 5555`，以后直接用 `<IP>:5555`。

### 常见品牌打开 ADB 的方法

| 电视 | 怎么打开 |
|---|---|
| 小米 / Redmi | 设置 → 关于 → 连续按「产品型号」进入开发者模式；再到 设置 → 账号与安全，打开「ADB 调试」和「安装未知来源的应用」 |
| TCL / 雷鸟 | 设置 → 关于 → 本机信息，快速按遥控器「上、下、左、右」，在底部「更多」里打开 ADB |
| 索尼 / 原生 Android TV / Google TV | 设置 → 设备偏好设置 → 关于 → 连续按「内部版本号」7 次；再到开发者选项打开「USB 调试」或「网络调试」 |
| OPPO 电视（含 S1） | 设置 → 系统 → 关于本机 → 设备型号，按「上、上、右、右」再确认；再到开发者选项打开「USB 调试」。用户反馈；ColorOS TV 在 OPPO K9 上验证过 |
| 海尔 / 模卡 | 按电视机身上的信号源键，再用遥控器按「左、左、上、右」进入工厂菜单，只打开「ADB 调试开关」，不要动其他选项（有的机型在第二页 Other Option → adb debug；ZNDS 用户反馈，模卡 U65H3 等，未验证） |
| 极米 H3 | 设置里没有开发者选项。请用户在手机上下载第三方 ADB 开启器 APK，用极米手机 App 上传并安装，打开一次。做法见 `docs/devices/xgimi-h3.md`。不要代用户下载或运行该工具。5555 显示为 `device` 后再继续安装 |
| 极米 Z7X | 设置里没有开发者选项。请用户自己用 U 盘安装第三方 ADB 开启器并打开一次，做法见 `docs/devices/xgimi-z7x.md`。不要代用户下载或运行该工具。5555 显示为 `device` 后再继续安装 |
| 海信 / Vidda（VIDAA） | 普通设置里看不到开发者选项，要先进工厂菜单。设置 → 声音，关闭 **杜比全景声**；再到 设置 → 声音 → 专业音响设置 → **声音平衡**，进入滑块后快速交替按 **确认** 和 **菜单**，左上角出现绿色 **M** 后按 **菜单** 打开工厂菜单；在 **选项** 里把 **To Fac** 从 `U` 改成 `M`，关机重启。只改这一项，别动其他选项。重启后如果停在搜台页面，按主页键再按菜单，把开机信号源改成主页。然后到 设置 → 全部设置，连续按 **菜单** 打开原生设置（有的机型在 设置 → 关于 → 本机信息）；关于手机 → 连续按 **版本号**，再到 系统 → **开发者选项**，打开 **USB 调试** 和 **无线调试**。不同机型的菜单可能不同，见 `docs/devices/adb-by-brand.md`。**开始前先把风险告诉用户、得到同意**：工厂菜单里有清空数据、调屏参的选项，按错会出事；教程原作者说反复改 To Fac 可能让 USB 失灵，要全部重置电视（清掉设置和数据）才恢复，所以只改一次 |
| 原生 Android TV / Google TV、索尼等 | 设置 → 设备偏好设置 → 关于 → 连续按 **内部版本号**（Build，不是「Android 版本」，按错了会出彩蛋，按返回键退出即可）7 次，再到开发者选项打开 **USB 调试**（也可能叫「网络调试」） |

电视 IP 一般在 设置 → 网络 → 已连接的网络 里。

**打不开 ADB 的机型**：老乐视、荣耀智慧屏、老康佳等，直接告诉用户不支持，不要反复尝试。

## 3. 检查 Android 版本

```bash
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.version.release
```

- 第一条是 **21 或更大**：继续安装，从第 4 步开始。
- 第一条是 **20 或更小**（Android 4.4 及以下）：停止并说明 PlanYourTV 需要 Android 5.0 或更高版本，Android 4.x 不支持，也不再提供 Lite APK。
- 没有输出或报错：先检查 `adb devices` 是否仍是 `device`，不要猜版本。

## 4. 下载并安装

**PlanYourTV 本身就是桌面，但“另一个桌面已安装”不等于安装冲突。** Android 允许同时安装多个桌面，只有默认桌面会在按 Home 时打开。官方安装器会检测 CleanYourTV（`com.gathin.tvhome`）、Aerial / HaloTV（`app.orchard.tv`）、Aerial Lite（`app.orchard.tv.lite`）、Quiet TV（`home.quiet.tv`、`com.coocaa.quiettv`）等第三方桌面并默认保留，安装继续；装好后把 PlanYourTV 设为默认桌面即可。不要因为检测到其他桌面就停止安装，也不要自动卸载它们。电视自带桌面和任何系统应用都不在这次桌面清理的范围内（语音助手的可选工具见对应章节）。

手动安装时，先在下载 APK 前运行：

```bash
adb shell pm list packages -3
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME -c android.intent.category.DEFAULT
```

这些命令用于检测和告知，不是安装前置条件。用户明确要求清理时，只卸载同时满足以下条件的包：在 `pm list packages -3` 的第三方列表中、出现在 HOME 查询结果里（或属于上面的已知包名），且不是 PlanYourTV 自身 `com.planyourtv.tv`。升级时 PlanYourTV 自己也会出现在这些列表里，绝不能卸载它。先告诉用户卸载会删除该桌面的数据；用户确认后运行 `adb shell pm uninstall <包名>`，再用 `adb shell pm path <包名>` 确认没有输出。`cmd` 不可用时，至少逐个检查上面的已知包名。用户没有明确要求时，保留这些桌面，继续安装。

先读取 GitHub Release 的版本号（输出形如 `vX.Y.ZZZ`，不要用任何文档里写死的版本号判断）。**下载 APK 时优先使用 Gitee 同一版本的 Release，国内下载明显更快**；Gitee 没有该版本或打不开时，再用官网，最后用 GitHub。官网可能因部署延迟落后，版本不一致时不要安装官网旧包。任一命令失败、输出为空或不是 `v` 开头时停止，不要继续使用本机残留的旧 APK：

```bash
VERSION=$(curl -fsSL https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt)
echo "$VERSION"
```

优先从 Gitee 下载对应版本。下载前先删除上次可能残留的同名文件，避免下载失败时误装旧包（macOS/Linux 用 `rm -f`，Windows PowerShell 用 `Remove-Item -Force -ErrorAction SilentlyContinue`）：

```bash
rm -f planyourtv-standard.apk
curl -fL -o planyourtv-standard.apk "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/planyourtv-standard.apk"
adb install -r -i com.planyourtv.tv planyourtv-standard.apk
```

Gitee 没有该版本或下载失败时，改用官网同版本；官网也落后时，再用 GitHub Release 资产：

```bash
rm -f planyourtv-standard.apk
curl -fL -o planyourtv-standard.apk "https://planyourtv.me/download/planyourtv-standard.apk"
# 或：
curl -fL -o planyourtv-standard.apk "https://github.com/heimi51168/planyourtv/releases/download/${VERSION}/planyourtv-standard.apk"
adb install -r -i com.planyourtv.tv planyourtv-standard.apk
```

如果 `curl` 失败或 APK 文件不存在，停止并贴出输出，不要继续执行 `adb install`。如果电视上已经装了旧版，直接 `adb install -r -i com.planyourtv.tv` 覆盖升级，数据会保留；不要先卸载。

`-i com.planyourtv.tv` 把安装来源标记为 PlanYourTV 自己。Android 只允许来源是应用自己的安装静默自更新，也允许应用更新自己；省略它会让应用内的第一次自动升级失效，需要用户手动更新一次后才恢复。如果本机 adb 报不认识 `-i`，去掉 `-i` 重试，并提醒用户装好后先在控制中心手动更新一次。

输出必须是 `Success`。如果固件拒绝安装桌面类 App，或返回已知的安装限制错误
（`INSTALL_FAILED_USER_RESTRICTED`、`INSTALL_FAILED_VERIFICATION_FAILURE`、
“install apk has be disabled from pm”），改用 guard 版本重试：

```bash
rm -f planyourtv-guard.apk
curl -fL -o planyourtv-guard.apk "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/planyourtv-guard.apk"
adb install -r -i com.planyourtv.tv planyourtv-guard.apk
```

Gitee 不可用时，改用官网或 GitHub 的同一版本 guard 包：

```bash
rm -f planyourtv-guard.apk
curl -fL -o planyourtv-guard.apk "https://planyourtv.me/download/planyourtv-guard.apk"
# 或：
curl -fL -o planyourtv-guard.apk "https://github.com/heimi51168/planyourtv/releases/download/${VERSION}/planyourtv-guard.apk"
adb install -r -i com.planyourtv.tv planyourtv-guard.apk
```

不要修改 manifest，不要为了让安装成功去卸载系统桌面。

常见安装失败：

| 输出 | 处理 |
|---|---|
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / `INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES` | 电视上已有另一个签名的 PlanYourTV。**不要直接卸载**：卸载会丢失规则、题库、壁纸和照片。先问用户是否接受丢失数据；用户同意后再 `adb uninstall com.planyourtv.tv`，然后重装。 |
| `INSTALL_FAILED_OLDER_SDK` | 电视低于 Android 5.0。停止安装，说明 Android 4.x 不受支持，换 APK 也不能解决。 |
| 固件提示不允许安装桌面类 App | 改用 `planyourtv-guard.apk`；仍失败就停止并贴出输出。 |
| `INSTALL_FAILED_USER_RESTRICTED` / `INSTALL_FAILED_VERIFICATION_FAILURE` / “install apk has be disabled from pm” | 固件拒绝 standard。改用 guard 重试；仍失败就停止并贴出输出，由用户决定下一步。 |

安装后确认版本和安装来源：

```bash
adb shell dumpsys package com.planyourtv.tv | grep -E "versionName|installerPackageName"
```

把输出的 `versionName` 与前面 `version.txt` 的值对比（去掉开头的 `v`，guard 版本再去掉结尾的 `-guard`），两者应一致。不一致说明下载到了旧文件或 CDN 旧缓存：停下来重新下载并核对，不要继续，也不要假装成功。`installerPackageName` 应该也是 `com.planyourtv.tv`；如果是 `null`，说明没有带上 `-i` 或旧版本覆盖安装还没刷新来源，让用户在控制中心手动更新一次并重新核对。

## 5. 授予只有 ADB 能给的权限（Android 7+ 优先走内置 Shizuku）

TV 版 APK 也内置了同一个 Shizuku 助手（`standard` / `guard` 都带）。**Windows / macOS / Linux 原生安装器已自动启动应用并执行内置 Shizuku 助手**；手动兜底时也先启动应用并执行它（一条命令，Windows / macOS / Linux 相同）：

```bash
adb shell am start -n com.planyourtv.tv/app.orchard.tv.MainActivity
sleep 5
adb shell sh /sdcard/Android/data/com.planyourtv.tv/files/shizuku/start.sh
```

- 输出 `Payload missing` / `No such file`：应用还没启动过或安装包不带内置助手；执行上面的启动命令并等 5 秒后重试。
- 输出「Shizuku is running; the app is applying permissions and the owner attempt.」：应用会按 TV 权限集自动开启 `ACCESS_FINE_LOCATION`、`WRITE_SECURE_SETTINGS`、`WRITE_SETTINGS`、`GET_USAGE_STATS`、`SYSTEM_ALERT_WINDOW`、`REQUEST_INSTALL_PACKAGES`、`ACCESS_RESTRICTED_SETTINGS`（Android 13+）、TCL/FFALCON 自启动 app ops、无障碍、通知监听，尝试固定静态 IP（Android 11+ 且连 Wi-Fi；否则跳过），并做一次有界的防卸载（Device Owner）尝试——**TV 的 Device Owner 不是必须的，失败或账号冲突属正常，不阻断安装，也不要为它恢复出厂设置**。
- 助手提交后以应用「状态检查」为准；**正常不需要逐项探测权限 / 回读**。下面的逐条命令只在助手不可用、Android 5/6、旧版 APK 或用户报告红行时作为兜底。

仅兜底时逐条运行（每条独立，某一条报错可以继续，但要记录下来）：

```bash
adb shell pm grant com.planyourtv.tv android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.planyourtv.tv android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.planyourtv.tv SYSTEM_ALERT_WINDOW allow
adb shell appops set com.planyourtv.tv WRITE_SETTINGS allow
adb shell appops set com.planyourtv.tv REQUEST_INSTALL_PACKAGES allow
adb shell appops set com.planyourtv.tv GET_USAGE_STATS allow
adb shell appops set com.planyourtv.tv android:get_usage_stats allow
adb shell appops set com.planyourtv.tv ACCESS_RESTRICTED_SETTINGS allow
# TCL / FFALCON 自启动相关 app ops（其他固件不认识，失败属正常）
for op in APP_AUTO_START APP_ASSOC_START AUTO_START ASSOC_START; do
  adb shell appops set com.planyourtv.tv "$op" allow
done
adb shell cmd notification allow_listener com.planyourtv.tv/app.orchard.tv.guard.RevivalListener
```

这些权限的用途：

| 权限 | 用途 |
|---|---|
| `ACCESS_FINE_LOCATION` | 读取 Wi-Fi 名称用于显示；社区版本不上传位置 |
| `WRITE_SECURE_SETTINGS` | 固件修改安全设置后，让 Home Guard 保持启用 |
| `SYSTEM_ALERT_WINDOW` | 显示倒计时、开机恢复桌面 |
| `WRITE_SETTINGS` | 调整屏幕亮度 |
| `REQUEST_INSTALL_PACKAGES` | 用户主动在应用内下载并安装更新 |
| `GET_USAGE_STATS` | 在无障碍服务看不到前台应用时检测当前 App |
| `ACCESS_RESTRICTED_SETTINGS` | Android 13+ 从文件安装时允许启用无障碍服务 |
| TCL / FFALCON 自启动 app ops | TCL/雷鸟固件开机自启动（其他固件不支持，失败属正常） |
| 通知监听 | 固件强制停止后重新绑定守护 |

Android 6/7 没有 `cmd notification` 时，追加监听器，不要覆盖已有的服务：

```bash
LISTENER="com.planyourtv.tv/app.orchard.tv.guard.RevivalListener"
CURRENT=$(adb shell settings get secure enabled_notification_listeners | tr -d '\r')
case "$CURRENT" in
  *"$LISTENER"*) ;;
  ""|null) adb shell settings put secure enabled_notification_listeners "$LISTENER" ;;
  *) adb shell settings put secure enabled_notification_listeners "${CURRENT}:${LISTENER}" ;;
esac
```

**静态 IP（不是权限）**：内置助手在 Android 11+ 且已连 Wi-Fi 时会把当前 Wi-Fi 固定为静态 IPv4（复用当前地址、网关和 DNS）；没有 Wi-Fi 或低于 Android 11 会跳过，不算失败。没有可直接手工执行的 ADB 命令。

### 防卸载（电视版可选；手机/平板版必须取得 Device Owner，见手机章节第 4 节）

「防卸载」让系统阻止普通卸载 PlanYourTV。**电视版不是必需步骤**（很多电视获取不到 Device Owner；只在用户明确要求时开启，Shizuku 自动尝试失败或账号冲突属正常，不要为它恢复出厂设置）；**手机/平板版（`com.planyourtv.phone`）必须取得 Device Owner（完整防护）**，账号冲突处理和失败处理按「手机 / 平板版安装」第 4 节执行。

| 安装的版本 | 可设置的权限 | 效果 |
|---|---|---|
| 电视版 `com.planyourtv.tv` | 设备所有者（device owner） | 可选；完整防护；退出只能在本应用内完成 |
| 手机/平板版 `com.planyourtv.phone` | 设备所有者（device owner） | **必须**；完整防护，额外可把本应用固定为默认桌面 |

电视版设备所有者只能通过电脑 ADB 或内置 Shizuku 助手设置一次，要求设备上没有任何账号；手机版见手机章节第 4 节（内置助手优先，不要用配置文件所有者代替）。下面的手动步骤用于电视版（或手机版显式要求助手代做时）。

1. 检查设备上是否有账号（两种权限都必须先过这一关）：

```bash
adb shell dumpsys account | grep -E "Accounts: [0-9]+"
```

输出必须是 `Accounts: 0`（或没有账号行）。只要还有账号，**立即停止**：不要执行设置命令，不要替用户删除或退出账号，也不要反复重试。把输出交给用户，说明必须由用户本人到系统设置里退出或删除所有账号（包括本应用可能留下的「保活账号」）；等用户处理完，并且**用户再次明确要求你重试**后，才可以从本步重新检查一遍再继续。

查到账号时，可以请用户打开本应用的「控制中心 → 防卸载」：「账号设置」会直接打开系统账号页（手机/平板优先打开厂商账号中心），用户在那边自行退出或删除账号；「移除保活账号」只删除本应用自己的保活账号，设备所有者设置成功后会自动重建，放弃设置时可在同页点「恢复保活账号」。账号始终由用户本人处理，助手不要代为删除。

2. 检查是否已有所有者：

```bash
adb shell dpm list-owners
```

旧系统没有这个命令时用 `adb shell dumpsys device_policy | grep -i owner`。如果已经有其他应用是设备所有者或配置文件所有者，**立即停止**：不要抢占、清除或修改别人的所有者，把输出交给用户，由用户自己决定是否移除；用户再次明确要求重试后，才可以从本步重新检查。

3. 设置（只运行与所装版本及用户选择对应的一条）：

```bash
# 电视版：设备所有者（完整防护）
adb shell dpm set-device-owner --user 0 com.planyourtv.tv/app.orchard.tv.owner.OwnerAdminReceiver
# 手机/平板版（必须；见手机章节第 4 节）：设备所有者
adb shell dpm set-device-owner --user 0 com.planyourtv.phone/app.orchard.tv.owner.OwnerAdminReceiver
```

设备所有者成功时输出 `Success: Device owner set to package ComponentInfo{...}`。

**失败即停，尤其是账号冲突**：如果输出包含 `Not allowed to set the device owner because there are already some accounts on the device`，说明账号冲突还没有解决：立即停止，不要重试、不要删除账号、也不要改跑另一条设置命令；按第 1 步要求用户自行解决账号后，等用户再次明确要求重试。其他失败输出同样原样贴给用户并停止，不要循环重试；手机版不要用 `dpm set-profile-owner` 代替 Device Owner。

4. 验收：

```bash
adb shell dpm list-owners
```

确认列出的是刚设置的包和 `OwnerAdminReceiver`。电视版若用户要求开启，再请用户打开本应用的「控制中心 → 防卸载」核对「完整防护」；手机版必须为 Device Owner 且显示「完整防护」（「基础防护」不算成功）。两边不一致时把原始输出都给用户，不要谎报成功。

5. 退出由用户在应用内完成：「控制中心 → 防卸载 → 退出防卸载」，连续确认两次。退出后才能普通卸载本应用。**不要**由助手直接执行 `clearDeviceOwnerApp` 等命令，除非用户明确要求并理解后果。

在声明了电话功能却没有电话服务的设备上（常见于部分电视），设备所有者无法在机内退出，只能重置系统；开启前必须先向用户说明。设备所有者不能从应用内部授予；本应用内的「防卸载」页只显示状态、开关和账号入口，不显示 ADB 命令。

## 6. 启动并编译（编译可选）

```bash
adb shell am start -W -n com.planyourtv.tv/app.orchard.tv.MainActivity
sleep 5
adb shell cmd package compile -m speed -f com.planyourtv.tv
```

启动后即可使用。最后一条是设备端 dex 编译，让首次打开更流畅，可能要几十秒；**不是必须的**，安装器默认跳过（需要时加 `-Compile`），系统之后也会在后台自行编译。

## 7. 设为默认桌面（尽力而为）

默认桌面是**尽力而为，不是必须**：设不上时只要启用「桌面守护（无障碍）」，它会负责把 PlanYourTV 拉回前台。下面是推荐步骤：

1. 请用户按遥控器主页键。
2. 系统询问「使用哪个应用」时，选择 **PlanYourTV**，再选「始终」或「总是」。
3. 如果固件仍然回到自带桌面，请用户在电视的 **无障碍 / 辅助功能** 设置里启用 PlanYourTV 的 **Home Guard**。不要停用自带桌面。
4. 如果电视的无障碍设置里没有入口，可以让用户先打开 PlanYourTV 的家长中心，按屏幕提示启用桌面守护。
5. PlanYourTV 只声明一个无障碍服务：开启「PlanYourTV 桌面守护」/「Home Guard」一项即可；键盘 Esc 当返回也由同一个服务处理，没有第二个无障碍开关需要开启。

在用户明确同意的情况下，也可以用 ADB 把 Home Guard 追加到现有无障碍服务列表（**不要覆盖其他服务**）：

```bash
GUARD="com.planyourtv.tv/app.orchard.tv.guard.HomeGuardService"
CURRENT=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
case "$CURRENT" in
  *"$GUARD"*) ;;
  ""|null) adb shell settings put secure enabled_accessibility_services "$GUARD" ;;
  *) adb shell settings put secure enabled_accessibility_services "'$CURRENT:$GUARD'" ;;
esac
adb shell settings put secure accessibility_enabled 1
```

然后确认服务真的绑定，而不只是写进了设置：

```bash
adb shell dumpsys accessibility | grep -i -E 'PlanYourTV|HomeGuardService'
```

## 8. 验收（必须做）

权限由内置 Shizuku 自动应用，正常不需要探测权限；本节只验收默认桌面 / Home Guard / 版本。原样运行并贴出输出：

```bash
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep -E "Bound services|Crashed services|PlanYourTV"
adb shell dumpsys window | grep mCurrentFocus
adb shell dumpsys package com.planyourtv.tv | grep versionName
```

Windows 上把 `grep` 换成 `findstr`。

检查：

- 默认桌面：`resolve-activity` 返回 `com.planyourtv.tv/...` 最佳；**如果返回原桌面，只要 `enabled_accessibility_services` 包含 Home Guard 且 `dumpsys accessibility` 的 `Bound services` 里有 PlanYourTV（且 `Crashed services` 不含它）/ 按主页键后 `mCurrentFocus` 回到 `com.planyourtv.tv`，也算通过（默认桌面尽力而为，不要求一定切成功）**。
- `dumpsys activity services` 里 `ServiceRecord` 带 `app=ProcessRecord` **不算**绑定：进程在但无障碍服务可能已经崩溃/未绑定。以 `dumpsys accessibility` 为准。
- 主页键复验：`adb shell input keyevent KEYCODE_HOME`，等 2～3 秒再看 `dumpsys window | grep mCurrentFocus`，应包含 `com.planyourtv.tv`。刚装完第一次按主页键可能因无障碍服务短暂重建（ANR/重启）而回到原桌面；等 5～10 秒再按一次仍能回到 PlanYourTV 才算通过，不要只看第一次按键。
- `mCurrentFocus` 在按主页键后包含 `com.planyourtv.tv`，或用户已确认看到 PlanYourTV 桌面。
- `versionName` 与 GitHub Release 的 https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt 一致（官网可能延迟；去掉开头的 `v`，guard 版本再去掉结尾的 `-guard`）。
- `enabled_accessibility_services` 包含 Home Guard（如果启用了）。

没有这些输出，不要说「安装成功」。

## 9. 安装完成后提醒用户

1. 在电视上打开 **PlanYourTV → 家长中心**，把默认 PIN `123456` 改掉。
2. 首次开启会显示一次性恢复码，让用户拍照保存；恢复码丢失后只能卸载重装。
3. 在家长中心设置工作日/周末时段、每日额度、单次上限和休息时间。
4. 勾选可以看的娱乐 App，以及学习 App（学习 App 不计时）。
5. 在手机设置页配置题库和答题规则。可以手动导入 `.json` / `.txt` 题库或粘贴单选题、多选题，也可以选择已有标签或新建标签；导入前会预览重复和剩余容量。AI 出题是可选的，支持 DeepSeek、GLM、Kimi、通义千问、豆包等 OpenAI 兼容服务商预设：家长选择服务商后，到自己账号的控制台创建 API Key，在手机设置页原样粘贴并点「测试连接」。不同服务商的密钥格式不同，按控制台提供的内容填写即可；不要向家长索要 Key，也不要把它写进日志或报告。语音读题默认使用 Bing，可在家长中心关闭；开启时题目和答案文字会发送给 Bing。改用 DeepSeek 时，由家长自己的 Key 和额度承担。
6. 安装完成后关闭无线 ADB，或至少不要把它暴露到公网。

## 可选：禁用语音助手（电视 / 手机 / 平板，默认不执行）

电视、手机或平板自带的语音助手可能被遥控器语音键、远场唤醒、系统助手键或语音唤醒直接拉起，绕过 PlanYourTV 桌面。本节是一套**可选、可恢复**的 ADB 工具，只处理表内已验证的系统语音助手；它**不会随安装器自动运行**，必须取得用户明确同意后才能执行。用户不需要、不同意，或设备不在支持列表内时，跳过本节，继续正常安装。

### 支持范围

判断依据是 Release 中的 `assistant_packages.tsv`。脚本只对**品牌、机型、Android 版本都匹配**且 `verified=own|upstream` 的行执行写操作；其他机型只检测（`detect`），不会自动停用。当前已验证：

| 品牌 | 已验证机型 | 动作 |
|---|---|---|
| 小米 / 红米 | MiTV-MFTR0（Android 14） | 停用小米语音（实机验证：遥控语音提示「语音不可用」）；同厂商共享 UID 的语音组件保持不动 |
| TCL | T7K 国行（Android 11） | 停用小T助手（上游验证；恢复链路未验证，需人工确认） |
| 雷鸟 / FFALCON | 鹤7 75R79A（Android 14） | 只走厂商 guard 通道，脚本只报告，不执行 ADB 停用 |
| 海信 / VIDAA | VIDAA_TV（MT9603，Android 11） | 批量停用语音包，保留处理 APK 安装的 VIDAA 系统组件 |
| 海信 | 55U8N（Google TV 12） | 卸载 Google Assistant 并清空 assistant 槽；停用 HiAlexa（上游验证） |
| vivo（手机） | V2309A（Android 16） | 停用 `com.vivo.ai.copilot`（实机验证，用户确认语音助手已关闭）；受系统保护的语音唤醒包只检测，不写 |
| 小米 / 红米（手机） | 23078RKD5C（Redmi K60 Ultra，HyperOS 3 / Android 16） | 用 `pm uninstall -k --user 0` 卸载当前用户的语音助手与语音唤醒组件（实机验证，用户确认）；保留应用数据，`restore` 用 `install-existing` 装回 |
| 华为（手机） | ELS-AN00（P40 Pro，EMUI 14.2 / Android 12） | 停用 `com.huawei.vassistant`（实机验证，用户确认语音助手已关闭）；其他华为 / HarmonyOS 机型只检测 |
| OPPO（平板） | OPD2301（Android 14） | 停用 `com.heytap.speechassist` 与 `com.oplus.ovoicemanager.wakeup`（实机验证，用户确认语音助手已关闭）；其他 OPPO 机型只检测 |
| 荣耀（平板） | NDL-W09（Android 16） | 停用 `com.hihonor.magicvoice`（实机验证，用户确认）；该服务同时承载字幕 / 朗读，关闭后相关功能不可用；其他荣耀机型只检测 |
| 联想（平板） | TB350FU（Android 14） | 停用 `com.lenovo.levoice_agent` 与 `com.lenovo.levoice.trigger`（实机验证，用户确认）；其他联想机型只检测 |
| 一加（手机） | LE2110（ColorOS 14 / Android 14） | 停用 `com.heytap.speechassist` 与 `com.oplus.ovoicemanager.wakeup`（实机验证，用户确认）；其他一加机型只检测 |
| 其他品牌 / 机型 | — | 只检测，不写 |

具体包名、证据和恢复方式只在 `assistant_packages.tsv` 里，**不要凭记忆写包名，也不要手工执行 `pm disable` / `pm uninstall` 代替脚本**。

手机 / 平板只走 **USB 数据线 + USB 调试授权**，命令使用 `--serial <设备序列号>`（序列号来自 `adb devices`）；不要用 `--tv`、无线 ADB 或猜配对码。电视仍使用 `--tv <电视IP>` 或已连接的 `--serial`。

### 下载（三平台同一批文件）

从与 `version.txt` 相同的 Release 下载四个文件到同一个目录：`policy-assistant.sh`、`policy-assistant.ps1`、`policy-assistant.bat`、`assistant_packages.tsv`。国内优先 Gitee，其次官网，最后 GitHub：

```bash
VERSION=$(curl -fsSL https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt)
for f in policy-assistant.sh policy-assistant.ps1 policy-assistant.bat assistant_packages.tsv SHA256SUMS; do
  curl -fL -O "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/${f}"
done
```

官网备用：`https://planyourtv.me/download/policy-assistant.sh`（其余三个同名文件在同一目录）；GitHub 回退：`https://github.com/heimi51168/planyourtv/releases/latest/download/<文件名>`。用同一 Release 的 `SHA256SUMS` 逐一核对这四个文件的 SHA-256（Windows：`certutil -hashfile <文件> SHA256`；macOS/Linux：`sha256sum <文件>` 或 `shasum -a 256 <文件>`）。四个文件必须来自同一版本，版本不一致就重新下载。

### Windows 10/11（PowerShell 5.1 / 7，不需要 Bash）

前提：电视已打开 ADB 并完成授权（安装流程的无线 ADB 仍开着）；手机 / 平板已用 USB 数据线连接，并在设备上允许 USB 调试。装过 PlanYourTV 的 Windows 安装器时，`adb.exe` 通常已在 `%LOCALAPPDATA%\PlanYourTV\platform-tools`，脚本会自动查找；也可以用 `--adb <path>` 指定。

在四个文件所在目录打开 `cmd.exe`：

```bat
policy-assistant.bat --tv <电视IP> detect
policy-assistant.bat --tv <电视IP> apply --yes
policy-assistant.bat --tv <电视IP> verify
policy-assistant.bat --tv <电视IP> restore --yes
```

`.bat` 只是入口，真正执行的是同目录的 `policy-assistant.ps1`（BAT 已带 `-ExecutionPolicy Bypass`）。也可以直接运行：

```bat
powershell -NoProfile -ExecutionPolicy Bypass -File .\policy-assistant.ps1 --tv <电视IP> detect
```

`--tv` 不带端口时自动用 `:5555`。电视的无线调试端口是随机值或走 USB 时，先 `adb connect <目标>`，再用 `--serial <serial>`；不要猜配对码。

手机 / 平板（USB，序列号来自 `adb devices`）：

```bat
policy-assistant.bat --serial <设备序列号> detect
policy-assistant.bat --serial <设备序列号> apply --yes
policy-assistant.bat --serial <设备序列号> verify
policy-assistant.bat --serial <设备序列号> restore --yes
```

### macOS / Linux（Bash）

前提：`adb` 在 `PATH` 中（macOS：`brew install android-platform-tools`；Linux：安装发行版的 `adb` / `android-tools`），或安装时已用它连过电视。首次下载后加执行权限：

```bash
chmod +x policy-assistant.sh
./policy-assistant.sh --tv <电视IP> detect
./policy-assistant.sh --tv <电视IP> apply --yes
./policy-assistant.sh --tv <电视IP> verify
./policy-assistant.sh --tv <电视IP> restore --yes
```

手机 / 平板（USB）：

```bash
./policy-assistant.sh --serial <设备序列号> detect
./policy-assistant.sh --serial <设备序列号> apply --yes
./policy-assistant.sh --serial <设备序列号> verify
./policy-assistant.sh --serial <设备序列号> restore --yes
```

### 执行顺序（三平台一致）

1. **先 `detect`（只读，默认命令）。** 把原始输出给用户：设备类型（电视 / 手机 / 平板）、品牌、机型、SDK、匹配到的行和当前状态。没有匹配行，或目标包已经是停用状态，就停在这里，不要换包名硬试。手机 / 平板确认 `--serial` 指向的正是用户同意处理的那台设备。
2. **取得明确同意。** 说明将停用/卸载哪些语音组件、影响（遥控语音键、远场唤醒、个别机型恢复要人工）和恢复方式。用户不同意就停止，不执行任何写命令。
3. **`apply --yes`**（或只跑 `disable --yes` / `uninstall --yes`）。`--yes` 是写操作前置；脚本会先快照，逐包核对核心包、已验证、具体机型和当前状态，已处理过的不重复执行。**不要**跳过脚本自己跑 `pm disable` / `pm uninstall`。
4. **`verify` 核对。** 与预期不一致就照实报告，不要说成功。
5. **让用户在设备上逐项确认：** 电视检查遥控语音键、远场唤醒（如果有）、待机/唤醒、关机、OTA/固件升级、设置、儿童模式、重启开机；手机 / 平板检查系统助手键 / 语音唤醒、语音输入与朗读、电话与录音、桌面键与最近任务、重启。任何一项异常，立刻 `restore --yes` 并重新验证。
6. **重启要先征得同意。** 不要自行重启；用户要重启时，停用后至少等 60 秒（Android 落盘延迟），或使用 `--reboot`（脚本会等 65 秒再重启）。
7. **恢复用 `restore --yes`**，按本机记录反向执行。部分行的官方恢复链路未验证（`restore=manual`），需要加 `--force`，并且必须人工复测。记录文件由脚本写在 state 目录（`detect` 会打印路径；Windows 默认 `%LOCALAPPDATA%\PlanYourTV\assistant`，macOS/Linux 默认 `~/.local/state/planyourtv/assistant`），不要删除，也不要把设备 IP、序列号或记录内容写进报告、日志或公开 Issue。
8. **电视固件 OTA / 手机系统更新可能重新启用或装回语音助手。** 升级后重新 `detect`，需要时再次执行；不要把一次禁用说成永久。

### 手机 / 平板的额外注意

- Android 16 / HyperOS 3 会拒绝 `pm disable-user`（`SecurityException: Cannot disable system packages`）；对应行使用 `pm uninstall -k --user 0`，脚本保留应用数据，恢复用 `cmd package install-existing --user 0`。**不要**改用「设置 → 应用 → 卸载」代替脚本，那会删除数据。
- vivo 的 `com.vivo.voicewakeup` 等唤醒包受系统保护，脚本只 `detect`；没有 root 不要尝试强制停用。
- 系统更新、恢复出厂设置或换机后，之前的停用可能失效；重新 `detect`，不要假设一次生效永久有效。

`discover` 只读，用于在未支持机型上查看候选包和 assistant 设置；只作报告，不能据此自行停用。

### 禁止

- 不要在用户没有明确同意时执行 `apply` / `disable` / `uninstall`，也不要把它们写进无人值守安装脚本。
- 不要操作 `assistant_packages.tsv` 之外的包，不要对 `keep` 行、核心系统包或 `verified=no` 的行执行写操作，也不要用「包名包含 voice/assistant」去猜。
- 手机 / 平板只对 TSV 里 `verified=own|upstream` 且机型匹配的行执行写操作；不要停用输入法、TTS、语音识别、无障碍、电话、系统更新等与语音助手无关的包，也不要用「包名包含 voice/assistant」去猜。
- 手机 / 平板只用 USB + `--serial`；不要用 `--tv` 或无线 ADB。
- 不支持、未验证的机型只报告 `detect` / `discover` 输出；不要宣称已验证。

## 10. 还原 / 卸载

先把默认桌面切回电视自带桌面，再运行：

```bash
adb shell am force-stop com.planyourtv.tv
adb shell pm uninstall com.planyourtv.tv
```

卸载会删除本机规则、题库、壁纸和照片。电视会回到自带桌面；用安装器清理选项明确卸载的其他第三方桌面不会自动装回。不要删除或停用电视自带桌面；不要动其他无障碍或通知监听服务。

## 11. 常见问题

- **Home Guard 启用了但不生效**：部分 TCL / 海信固件限制侧载无障碍服务；让用户在电视的安全、自启动、无障碍设置里允许 PlanYourTV，再启动一次。不要停用自带桌面。
- **按主页键仍回自带桌面**：确认无障碍服务已绑定；检查是否被固件清理。不要用卸载系统桌面的方式解决。
- **安装后很卡**：确认装的是 release APK，并执行第 6 步的 `cmd package compile`；debug 包不适合日常使用。
- **雷鸟 55S595C Ultra（MT9655）等只有「无线调试」的机型**：无线连不上（回 `STLS`、没有配对码）。请用户用 **USB A 对 A 双公线**把电视的 USB 2.0 口接到电脑，电视上会弹授权（C 对 A 线在 855S595C Ultra 上不行，#1473），授权后 `adb tcpip 5555` 再走无线；重启后要再接线执行一次。拿不到授权时能装但接管不了主页键。
- **TCL 推送安装前让电视停在桌面**：电视在播直播或 HDMI 画面时，多屏互动的确认框会被视频盖住看不见。
- **远程管理入口找不到**：社区构建默认关闭并隐藏远程管理（官方托管版可在手机端开通），这是预期行为；本地模式功能完整。
- **无法打开手机设置页**：确认手机和电视在同一 Wi-Fi，且 PlanYourTV 正在运行；页面只监听局域网，不要做端口转发。

## 12. 不要做的事

- 推荐通过电脑安装；其他安装方式不禁止，本项目未逐一验证。
- 下载 PlanYourTV APK 时优先使用 Gitee Release（国内速度更快）；Gitee 不可用时再用官网或 GitHub。
- 不要卸载、停用或恢复出厂设置任何系统应用。唯一例外是「可选：禁用语音助手（电视 / 手机 / 平板）」中经用户明确同意、由 `policy-assistant` 脚本处理的已验证机型。
- 未经用户明确要求，不要卸载其他第三方桌面；它们可以和 PlanYourTV 同时安装。
- 不要删除电视上不属于本次安装的文件。
- 不要把 5555 端口暴露到公网。
- 不要在未征得用户同意时重启电视。
- 不要把用户的 PIN、恢复码、电视 IP 或家庭信息写进报告、日志或公开 Issue。
