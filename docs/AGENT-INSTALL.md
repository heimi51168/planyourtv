# PlanYourTV 安装说明（给 AI 助手）

你在帮用户把 **PlanYourTV** 安装到 Android 电视上，并让它成为开机进入的桌面。PlanYourTV 是一个开源的 Android TV 儿童时间管理桌面，基于 Aerial，支持定时规则、单次计时、学习模式、答题解锁、本地题库，以及可选的多服务商 AI 出题（DeepSeek、GLM、Kimi 等）。

如果要装的是**手机 / 平板版**（孩子手机或平板上的儿童桌面），安装流程和电视完全不同：直接执行下面的「手机 / 平板版安装（USB ADB）」，不要套用电视的无线 ADB 步骤。

本文写给能在用户电脑上执行命令的 AI 助手，例如豆包电脑版 / 豆包工作版、WorkBuddy、千问电脑版、Claude Code、Codex、Cursor 或 Trae。手机版、网页版聊天只能把步骤告诉用户，不能执行命令；遇到这种情况，请直接让用户换到电脑版。

- 项目主页：https://github.com/heimi51168/planyourtv
- Gitee 下载（国内优先，速度更快）：https://gitee.com/liurumbo/planyourtv/releases
- 官网备用下载：https://planyourtv.me/download/
- 手机家长端（可选，Android 7.0+）：优先从上面的 Gitee Release 下载 `planyourtv-parent.apk`
- 手机/平板版（可选，与电视同版本）：`planyourtv-phone.apk`，包名 `com.planyourtv.phone`，是给 Android 5.0+ 孩子手机 / 平板使用的完整儿童桌面，独立签名；它不是电视 APK，也不是手机家长端，不要装到电视上。完整安装步骤见「手机 / 平板版安装（USB ADB）」，所有者授权差异见「手动兜底」第 5 节的「防卸载」小节
- 支持系统：Android TV 5.0+（API 21+）；Android 4.x 不支持；不需要 root
- 版本：以 GitHub Release 的 https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt 为准；Gitee 是同一版本的国内镜像，下载 APK 时优先用 Gitee；Gitee 没有该版本或打不开时，再用官网，最后用 GitHub。官网可能因部署延迟落后，版本不一致时不要安装官网旧包。不要使用任何文档里写死的版本号
- 上游与致谢：基于 Aerial（MIT）；感谢 pengchujin 与 Aerial 贡献者。详见项目 README、LICENSE 和 NOTICE。

## 0. 必须遵守的规则

1. **亲自在用户的电脑上运行命令**，不要只列步骤。每一步都看真实输出，不要猜。
2. **不要假装成功。** 最后必须完成「验收」，把原始输出贴给用户。没有看到输出，就不能说装好了。
3. **安装 PlanYourTV。** 推荐在用户的电脑上运行本项目安装器，APK 优先从 Gitee Release 获取（国内速度更快），Gitee 不可用时再用 `https://planyourtv.me/download/`；其他安装方式由用户选择，本项目未逐一验证。PlanYourTV 本身就是桌面，但 Android 允许同时安装多个桌面，只有一个默认桌面。安装器会检测其他第三方桌面并默认保留，安装照常继续；装好后把 PlanYourTV 设为默认桌面。**未经用户明确要求，不要卸载任何第三方桌面。** 只有用户明确要求清理时，才使用安装器的 `--remove-launchers` / `-RemoveLaunchers` 或手动卸载；这会删除对方数据，必须先征得同意。
4. **不要卸载、停用或修改任何系统应用**，包括电视自带桌面。不要恢复出厂设置，不要删除电视上的文件。只能删除这次安装自己下载的临时 APK。**唯一例外**是下面「可选：禁用语音助手（电视 / 手机 / 平板）」：只有在用户明确同意后，才能用该节指定的 `policy-assistant` 脚本，处理它列出的品牌/机型和已验证的行；其他任何 `pm disable` / `pm uninstall` 仍然禁止。
5. **重启电视前先征得用户同意。** 需要用户在电视上按遥控器时，明确告诉他按哪个键、选哪一项。
6. **失败就停下来。** 把命令和原始输出给用户看。需要更换 APK、安装其他工具或修改系统设置时，先征求用户同意，不要自行硬闯。
7. **不要设置或询问用户的家长 PIN，也不要询问 AI 出题的 API Key。** 安装完成后让用户自己在电视上修改默认 PIN，并保存一次性恢复码；AI 出题的 Key 由家长自己在手机设置页填写。

优先使用下面的原生安装器。它已经封装了电视发现、多台选择、APK 下载、授权、标准版到 guard 的已知拒绝回退和验收；除非安装器不适用，不要再让 AI 从头重写这些步骤。

### 手机家长端（可选）

电视装好后，家长可以用 Android 7.0+ 手机安装一个可选的家长端壳，用它扫码打开电视上的家长中心，之后不用每次重新扫码。它不是电视 APK，**不要装到电视上**；不装也不影响电视端使用。

- 下载（优先 Gitee，速度更快）：先在 Gitee Release 选择与 `version.txt` 相同的版本，再下载其中的 `planyourtv-parent.apk`：`curl -fL -o planyourtv-parent.apk "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/planyourtv-parent.apk"`
- 官网备用：https://planyourtv.me/download/planyourtv-parent.apk
- GitHub 回退：https://github.com/heimi51168/planyourtv/releases/latest/download/planyourtv-parent.apk
- 校验值：同一版本的 `SHA256SUMS`（Gitee Release 或官网下载目录）
- 安装：手机和电视连同一个 Wi-Fi。用手机浏览器打开下载链接，按系统提示允许浏览器安装未知应用；如果浏览器没有直接打开安装器，到手机的「文件管理 / 下载」里打开刚下载的 APK。
- 配对：打开家长端，扫描电视「家长中心」页面上的二维码。地址会保存在手机上，下次直接进入。
- 如果 Agent 不能操作手机，把下载链接和以上步骤原样发给用户。不要让用户从第三方站点下载 APK，也不要尝试把家长端安装到电视上。

## 手机 / 平板版安装（USB ADB）

本节只用于**手机 / 平板版**（`planyourtv-phone.apk`，包名 `com.planyourtv.phone`），即装在孩子手机 / 平板上的儿童桌面；目标是电视时跳过本节。它不是家长手机上的「手机家长端」（`planyourtv-parent.apk`），两者不要混淆，也不要装到电视上。

已实测品牌：**小米 / Redmi / POCO、OPPO（含 realme / OnePlus）、vivo（含 iQOO）、荣耀 Honor、联想 Lenovo**；其他品牌未实测，按通用路径执行，不要宣称已验证。

执行口径：一律 USB 数据线 + USB 调试，不走无线 ADB；状态检查每项先 ADB 并用回读确认，ADB 做不到就明确让用户手动开启并确认，**不允许假装成功**；只有「防卸载」需要用户处理账号冲突并再次明确授权；不 root、不卸载 / 停用系统应用、不删除用户数据。

### 1. 准备 USB 调试

开发者选项 → USB 调试（小米 / Redmi / POCO 另开「USB 安装」「USB 调试（安全设置）」；vivo / iQOO 部分机型另开「USB 调试（安全设置）」；OPPO / realme / OnePlus 必须打开「禁止权限监控」——开关名就是这几个字，打开它才是关闭权限监控——然后重新关开 USB 调试；找不到就在设置里搜索「权限监控」）。连接数据线，手机弹窗勾选「始终允许」。确认：

```bash
adb devices -l
adb shell getprop ro.product.manufacturer
adb shell getprop ro.product.model
adb shell getprop ro.build.version.sdk
```

只应有一台设备，多台时加 `-s <serial>`；SDK 必须 ≥ 21；确认型号是手机 / 平板而不是电视。

### 2. 下载并安装 phone APK

从 `version.txt` 确定版本，再下载同版本 APK（Gitee 优先，官网备用，GitHub 最后；官网落后时不要装旧包）：

```bash
VERSION=$(curl -fsSL https://github.com/heimi51168/planyourtv/releases/latest/download/version.txt | tr -d '\r\n')
curl -fL -o planyourtv-phone.apk "https://gitee.com/liurumbo/planyourtv/releases/download/${VERSION}/planyourtv-phone.apk"
```

Gitee 失败换 `https://planyourtv.me/download/planyourtv-phone.apk`，再失败用 GitHub。下载后核对同版本 `SHA256SUMS`（`sha256sum -c SHA256SUMS --ignore-missing`），然后：

```bash
adb install -r planyourtv-phone.apk
adb shell dumpsys package com.planyourtv.phone | grep -E "versionName|versionCode"
```

`versionName` 必须与 `VERSION` 去掉 `v` 后一致，不一致就停下重下。`INSTALL_FAILED_USER_RESTRICTED` 让用户打开 USB 安装 / USB 调试（安全设置）后重试一次；签名不一致时**不要自动卸载**，用户明确同意丢数据后才可 `adb uninstall`；包名不对立即停止。

### 3. 按状态检查逐项授权

打开应用「家长控制 → 状态检查」，覆盖页面里的每一行：3.1–3.14 按页面分组和顺序处理权限与服务，首行「防卸载」因需要账号授权单独放在第 4 节；命令成功不等于生效，必须回读。

**OPPO / realme / OnePlus 额外前提：** `pm grant`、`appops set` 或 `settings put secure` 报 `SecurityException` / `does not have android.permission...` / `uid 2000 does not have ...`，或回读仍是旧值时，是用户没开开发者选项里的「禁止权限监控」（或开了没重新开关 USB 调试）。让用户打开它（打开 = 关闭权限监控）、USB 调试关开一次、重新插线并允许 USB 调试，再重跑本节；仍失败按 3.2–3.13 的手动路径逐项开启，不要跳过或报成功。

**3.1 默认桌面**

```bash
adb shell cmd package set-home-activity com.planyourtv.phone/app.orchard.tv.MainActivity
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

最后一行应以 `com.planyourtv.phone/` 开头；被拒绝时再试：

```bash
adb shell cmd role add-role-holder --user 0 android.app.role.HOME com.planyourtv.phone
```

都失败就让用户手动：设置 → 应用 → 默认应用 → 主屏幕 → 「PlanYourTV」。不要停用系统桌面。若两条命令都被拒绝但桌面守护已运行，状态页显示「由桌面守护接管」也算通过，仍建议手动设为默认桌面。

**3.2 桌面守护（无障碍）** —— 只追加，不覆盖其他服务：

```bash
GUARD="com.planyourtv.phone/app.orchard.tv.guard.HomeGuardService"
CURRENT=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
case "$CURRENT" in
  *"$GUARD"*) ;;
  ""|null) adb shell settings put secure enabled_accessibility_services "$GUARD" ;;
  *) adb shell settings put secure enabled_accessibility_services "'$CURRENT:$GUARD'" ;;
esac
adb shell settings put secure accessibility_enabled 1
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep -i -E 'PlanYourTV|HomeGuardService'
```

回读缺 `HomeGuardService` 或系统未绑定，就让用户到 设置 → 无障碍 → 已安装的服务 →「PlanYourTV 桌面守护」开启。发现被其他家长控制类应用改写时，先停用冲突应用再重试，不要循环硬写。

PlanYourTV 只声明一个无障碍服务（桌面守护）：键盘 Esc 当返回也由同一个服务处理，不存在也不需要开启第二个无障碍服务。

**3.3 虚拟按键导航**

```bash
# 小米 / Redmi / POCO
adb shell settings put global force_fsg_nav_bar 0

# 荣耀 / 华为（写 settings 会被改回，必须切 overlay）
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton
# 旧语法（上一条不生效时再试）
adb shell cmd overlay enable-exclusive --category com.android.internal.navigation_bar_mode com.android.internal.systemui.navbar.threebutton
adb shell cmd overlay list | grep navbar.threebutton
# overlay 不可用时的厂商键回退
adb shell settings put secure secure_gesture_navigation 0

# vivo / iQOO（输出不是 null 时写旧键，否则写 AOSP 键）
LEGACY=$(adb shell settings get secure navigation_gesture_on | tr -d '\r')
if [ "$LEGACY" != "null" ] && [ -n "$LEGACY" ]; then
  adb shell settings put secure navigation_gesture_on 0
else
  adb shell settings put secure navigation_mode 0
fi

# 其他品牌（Lenovo 等）
adb shell settings put secure navigation_mode 0
```

回读 `navigation_mode`：0 = 三键，1 / 2 = 双键 / 手势；荣耀 / 华为 201 / 202 = 三键，105 / 106 = 手势。未切到三键就明确说明并给手动路径：小米 设置 → 桌面 → 系统导航方式 → 经典导航键；荣耀 设置 → 系统和更新 → 系统导航方式 → 屏幕内三键导航；vivo 设置 → 系统导航 → 导航方式 → 三键导航；其他在设置里搜「系统导航方式」。**不能谎报成功。**

**3.4 待机后自动回来（通知使用权）**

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

Android 6 / 7 没有 `cmd notification` 时只写 secure setting。回读必须含 `RevivalListener`；否则让用户手动：设置 → 应用 → 特殊应用权限 → 通知使用权 →「PlanYourTV 桌面守护」→ 允许。注意它不是「通知权限」，两个都要开。

**3.5 自启动** —— 没有可读状态，ADB 只能打开设置页，是否允许必须用户确认：

```bash
# 荣耀
adb shell am start -n com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity
# vivo / iQOO
adb shell am start -a com.iqoo.secure.BGSTARTUPMANAGER -p com.vivo.permissionmanager
```

打不开就给手动路径：小米 设置 → 应用设置 → 应用管理 → PlanYourTV → 自启动（并把省电策略设为「无限制」）；OPPO / realme / OnePlus 设置 → 应用管理 → 自启动管理 → 允许；vivo / iQOO 设置 → 应用与权限 → 权限管理 → 自启动 → 允许；荣耀 设置 → 应用和服务 → 应用启动管理 → PlanYourTV → 关闭「自动管理」，允许自启动 / 关联启动 / 后台活动；联想 设置 → 应用管理 → 自启动（不同 ZUI 名称不同）或在设置搜「自启动」；其他品牌在设置搜「自启动」。打开后请用户确认，不要反复执行 `am start`。状态检查里的「自启动设置」是动作行：荣耀、vivo 显示；小米 / OPPO / 联想不显示该行，只有说明文字；无论是否显示，都要用户确认已允许。

**3.6 后台弹出界面**

```bash
# 荣耀：系统设置搜索页（中文 ROM 用中文搜索词）
adb shell am start -a android.settings.APP_SEARCH_SETTINGS --es query "后台弹出界面" -p com.android.settings
```

其他品牌手动：小米 设置 → 应用设置 → 应用管理 → PlanYourTV → 其他权限 → 后台弹出界面 → 允许（部分 MIUI 无此项）；OPPO / realme / OnePlus 设置 → 应用管理 → PlanYourTV → 权限管理 → 后台弹出界面 → 允许；vivo / iQOO 设置 → 应用与权限 → 权限管理 → 权限 → 后台弹出界面 → 允许；荣耀 / 联想 / 其他在设置搜索「后台弹出界面」→ PlanYourTV → 允许。此项无可读状态，必须请用户确认。状态检查里的「后台弹出界面设置」目前只有荣耀显示该行；小米 / OPPO / vivo / 联想不显示行，只有说明文字；不显示不代表可以不设置。

**3.7 通知权限**（仅 Android 13 / SDK 33+）

```bash
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$SDK" -ge 33 ]; then
  adb shell pm grant com.planyourtv.phone android.permission.POST_NOTIFICATIONS
fi
adb shell dumpsys package com.planyourtv.phone | grep POST_NOTIFICATIONS
```

回读应为 `granted=true`；失败让用户手动 设置 → 应用 → PlanYourTV → 通知 → 允许通知。

**3.8 后台服务**

```bash
adb shell am start -W -n com.planyourtv.phone/app.orchard.tv.MainActivity
sleep 3
adb shell dumpsys activity services com.planyourtv.phone | grep -i GuardForegroundService
```

必须看到 `GuardForegroundService`；看不到就让用户打开「家长控制 → 状态检查 → 后台服务」点击重启，或退出重开。不要用 `force-stop` 循环重试。

**3.9 电池优化**

```bash
adb shell cmd deviceidle whitelist +com.planyourtv.phone
adb shell cmd deviceidle whitelist | grep com.planyourtv.phone
```

回读必须包含包名。失败时手动：小米 省电策略 → 无限制；OPPO / realme / OnePlus 应用耗电管理 → 允许后台活动；vivo / iQOO 后台耗电管理 → 允许后台高耗电；荣耀 应用耗电管理 → 允许后台活动（并在应用启动管理允许后台活动）；联想 / 其他 电池优化 → 不优化 / 不受限制。

**3.10 超级省电禁用** —— 当前已实测品牌都没有通过真机验证的超级省电包（OPPO / realme / OnePlus、vivo / iQOO 只是候选包，小米 / 荣耀 / 联想没有已知安全包），项目不会用未验证的命令禁用系统包，也不得手工 `pm disable-user` / `pm disable` 绕过。只能让用户手动 设置 → 电池 → 超级省电 / 省电模式 → 关闭或退出。状态检查可能显示「未验证 / 未禁用 / 部分禁用 / 不支持 / 无法读取」或灰色「已禁用（未验证）」，均属该品牌的预期限制（没有真机验证的包不会显示绿色「已禁用」），不是安装失败；无法读取先重新检查，不得为变绿而禁用系统包或谎报。

**3.11 使用情况访问**

```bash
adb shell appops set com.planyourtv.phone GET_USAGE_STATS allow
adb shell appops get com.planyourtv.phone GET_USAGE_STATS
```

回读应为 `allow`；失败让用户手动 设置 → 应用 → 特殊应用权限 → 使用情况访问 → PlanYourTV → 允许。

**3.12 悬浮窗（倒计时）**

```bash
adb shell appops set com.planyourtv.phone SYSTEM_ALERT_WINDOW allow
adb shell appops get com.planyourtv.phone SYSTEM_ALERT_WINDOW
```

回读应为 `allow`；失败让用户手动 设置 → 应用 → 特殊应用权限 → 显示在其他应用上层 → PlanYourTV → 允许。

**3.13 安装脚本还会授予的两项**（状态页不单列）

```bash
adb shell pm grant com.planyourtv.phone android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.planyourtv.phone REQUEST_INSTALL_PACKAGES allow
```

分别用于部分 ROM 强制停止后的守护恢复、应用内下载更新；同样回读，失败要说明影响，不静默跳过。

**3.14 联想平板：插键盘不自动进 ZUI 电脑模式（仅 Lenovo，安装时一次）**

仅当品牌是 `lenovo` 且 `settings get system enter_work_mode_from_keyboard` 有值时执行。ZUI 平板（真机验证：Lenovo TB350FU / ZUI 16）插入 USB 键盘会自动切到「电脑模式」，PlanYourTV 被挤到后台；这是安装流程的固定步骤，只关闭自动切换，不改变电脑模式本身：

```bash
adb shell settings put system enter_work_mode_from_keyboard 0
adb shell settings get system enter_work_mode_from_keyboard   # 必须是 0
adb shell settings get system zui_pc_mode
# 仅当返回 1 时退出；绝不能写 1
adb shell settings put system zui_pc_mode 0
adb shell settings get system zui_pc_mode                     # 必须是 0
```

回读不是 0 就停下，让用户打开 **设置 → 电脑模式 → 连接键盘时的系统模式 → 普通模式**，不要禁用系统应用；没有该键的联想机型跳过。仓库里的 `install_phone.sh install/repair` 会自动执行。

### 4. 防卸载（唯一需要用户处理账号冲突的项目）

强烈建议开启，但必须用户同意。**本文只有这一步需要用户处理账号冲突并在处理后再次明确授权重试。** 命令和失败处理严格按「手动兜底：第 1–12 步」第 5 节的「防卸载」小节：

```bash
adb shell dumpsys account | grep -E "Accounts: [0-9]+"   # 必须是 Accounts: 0
adb shell dpm list-owners
adb shell dpm set-device-owner --user 0 com.planyourtv.phone/app.orchard.tv.owner.OwnerAdminReceiver
```

有账号立即停止：不执行设置命令、不替用户删账号、不循环重试；等用户自己退出 / 删除全部账号（包括应用可能创建的保活账号）并再次明确要求重试后才继续。设备所有者失败且用户明确同意时，才可改试 `dpm set-profile-owner`（Android 7.0+，基础防护，无固定桌面能力）。遇到 `already some accounts on the device` 必须停下，不要改跑另一条命令。回读 `dpm list-owners`，再让用户在「家长控制 → 防卸载」核对：完整防护 / 基础防护；不一致就贴原始输出，不谎报。

### 5. 验收（必须做）

贴出原始输出：

```bash
adb shell dumpsys package com.planyourtv.phone | grep -E "versionName|versionCode"
adb shell settings get secure enabled_accessibility_services
adb shell settings get secure enabled_notification_listeners
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell dumpsys activity services com.planyourtv.phone | grep -i GuardForegroundService
adb shell appops get com.planyourtv.phone GET_USAGE_STATS
adb shell appops get com.planyourtv.phone SYSTEM_ALERT_WINDOW
adb shell cmd deviceidle whitelist | grep com.planyourtv.phone
adb shell dpm list-owners
```

联想平板再额外回读（其他品牌跳过）：`adb shell settings get system enter_work_mode_from_keyboard` 和 `adb shell settings get system zui_pc_mode` 都应为 0；然后让用户插一次 USB 键盘确认仍停留在 PlanYourTV。

请用户打开「家长控制 → 状态检查」逐行核对：防卸载 = 完整防护 / 基础防护（用户拒绝时显示未开启，属用户选择）；默认桌面 = 已设为默认 / 由桌面守护接管；桌面守护 = 运行中；虚拟按键导航 = 已开启；待机后自动回来 = 已开启；通知权限 = 已开启；后台服务 = 运行中；电池优化 = 不受限制；使用情况访问 = 已开启；悬浮窗 = 已开启；超级省电可能显示未验证 / 未禁用 / 部分禁用 / 不支持 / 无法读取或灰色已禁用（未验证），均属品牌限制（没有真机验证的包不会显示绿色已禁用），需用户确认系统设置已关闭，无法读取先重新检查；自启动设置（仅荣耀 / vivo 显示行）/ 后台弹出界面设置（仅荣耀显示行）是动作行，无可读状态，即使不显示该行也要用户确认已允许。任何一行不达标就按对应小节处理并重新验收；没有原始输出，以及用户对自启动设置 / 后台弹出界面设置和超级省电已关闭的确认，不能说安装成功。

### 6. 失败处理和禁止事项

失败先停下并保留命令、退出码和完整输出，不要无限重试；不要自动卸载 / `pm clear`（会清规则、题库、壁纸和照片），签名冲突只在用户确认后卸载；不要删除账号（只属于防卸载，且必须用户自己处理后再次明确要求重试）；不要用 ADB 禁用系统包；ADB 写入被忽略、无障碍被改写、默认桌面被拒、导航没切到三键、联想电脑模式回读不是 0 都要如实说明并给手动路径；不要写 `zui_pc_mode=1`，也不要为它禁用系统包；未实测品牌不要宣称验证（已实测仅小米 / Redmi / POCO、OPPO 含 realme / OnePlus、vivo 含 iQOO、荣耀、联想）。

## 0.1 快速路径：原生安装器（优先）

| 用户的电脑 | 入口 | 同目录必需文件 |
|---|---|---|
| Windows 10/11 | `install-windows.bat` | `install-windows.ps1` |
| macOS / Linux | `install-unix.sh` | `install.sh` |

优先从官网下载；打不开时，把基础 URL 换成 GitHub：

| 用途 | 官网基础 URL | GitHub 基础 URL |
|---|---|---|
| Windows | `https://planyourtv.me/tools/windows` | `https://raw.githubusercontent.com/heimi51168/planyourtv/main/tools/windows` |
| macOS / Linux | `https://planyourtv.me/tools` | `https://raw.githubusercontent.com/heimi51168/planyourtv/main/tools` |

Windows 10/11 在 PowerShell 里下载两个文件到同一目录，先做只读发现：

```powershell
$dir = Join-Path $env:TEMP "planyourtv-install"
$base = "https://planyourtv.me/tools/windows"
New-Item -ItemType Directory -Force $dir | Out-Null
curl.exe -fL "$base/install-windows.bat" -o "$dir\install-windows.bat"
curl.exe -fL "$base/install-windows.ps1" -o "$dir\install-windows.ps1"
& "$dir\install-windows.bat" -DiscoverOnly -Json -NonInteractive
$LASTEXITCODE
```

macOS/Linux 需要本机已有 `adb`：

```bash
dir=$(mktemp -d)
base=https://planyourtv.me/tools
curl -fsSL "$base/install-unix.sh" -o "$dir/install-unix.sh"
curl -fsSL "$base/install.sh" -o "$dir/install.sh"
chmod +x "$dir/install-unix.sh"
"$dir/install-unix.sh" --discover-only --json --non-interactive
```

`count == 1` 且 `status == "device"` 时直接安装；多台电视时把候选列给用户选择，再传
`-Select N` / `--select N` 或 `-TvIp <IP>` / `--ip <IP>`。完整参数、退出码和选择规则以
https://planyourtv.me/agent.md 为准。安装器默认开启 Keep ADB；需要安装后自己继续验收时，Windows
加 `-StayConnected`，macOS/Linux 加 `--stay-connected`。安装器默认保留其他第三方桌面；只有用户明确
要求清理时，才加 `-RemoveLaunchers` / `--remove-launchers`（会删除对方数据，先确认）。

Windows 7/8 不支持原生安装器；仍然可以按下面的手动步骤安装，但不要改用 Bash 版。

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
| OPPO 电视 | 设置 → 系统 → 关于本机 → 设备型号，按「上、上、右、右」再确认；再到开发者选项打开「USB 调试」 |
| 海尔 / 模卡 | 按电视机身上的信号源键，再用遥控器按「左、左、上、右」进入工厂菜单，只打开「ADB 调试开关」，不要动其他选项 |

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

**PlanYourTV 本身就是桌面，但“另一个桌面已安装”不等于安装冲突。** Android 允许同时安装多个桌面，只有默认桌面会在按 Home 时打开。官方安装器会检测 CleanYourTV（`com.gathin.tvhome`）、Aerial / HaloTV（`app.orchard.tv`）、Aerial Lite（`app.orchard.tv.lite`）、Quiet TV（`home.quiet.tv`、`com.coocaa.quiettv`）等第三方桌面并默认保留，安装继续；装好后把 PlanYourTV 设为默认桌面即可。不要因为检测到其他桌面就停止安装，也不要自动卸载它们。电视自带桌面和任何系统应用都不能卸载。

手动安装时，可以先运行下面的检测命令并告知用户；这不是安装前置条件：

```bash
adb shell pm list packages -3
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME -c android.intent.category.DEFAULT
```

用户明确要求清理时，只卸载同时满足以下条件的包：在 `pm list packages -3` 的第三方列表中、出现在 HOME 查询结果里（或属于上面的已知包名），且不是 PlanYourTV 自身 `com.planyourtv.tv`。升级时 PlanYourTV 自己也会出现在这些列表里，绝不能卸载它。先告诉用户卸载会删除该桌面的数据；用户确认后运行 `adb shell pm uninstall <包名>`，再用 `adb shell pm path <包名>` 确认没有输出。`cmd` 不可用时，至少逐个检查上面的已知包名。用户没有明确要求时，保留这些桌面，继续安装。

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

## 5. 授予只有 ADB 能给的权限

逐条运行。某一条报错可以继续，但要记录下来：

```bash
adb shell pm grant com.planyourtv.tv android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.planyourtv.tv android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.planyourtv.tv SYSTEM_ALERT_WINDOW allow
adb shell appops set com.planyourtv.tv WRITE_SETTINGS allow
adb shell appops set com.planyourtv.tv REQUEST_INSTALL_PACKAGES allow
adb shell appops set com.planyourtv.tv GET_USAGE_STATS allow
adb shell appops set com.planyourtv.tv android:get_usage_stats allow
adb shell appops set com.planyourtv.tv ACCESS_RESTRICTED_SETTINGS allow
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

### 防卸载（可选；手机/平板版强烈建议开启）

「防卸载」让系统阻止普通卸载 PlanYourTV。它**不是安装的必需步骤**：电视版只在用户明确要求时开启；手机/平板版（`com.planyourtv.phone`）强烈建议开启，但同样必须先征得用户同意。

两个版本可用的所有者权限不同：

| 安装的版本 | 可设置的权限 | 效果 |
|---|---|---|
| 电视版 `com.planyourtv.tv` | 设备所有者（device owner） | 完整防护；退出只能在本应用内完成 |
| 手机/平板版 `com.planyourtv.phone` | 设备所有者（device owner） | 完整防护；额外可把本应用固定为默认桌面，按 Home 键无法离开守护 |
| 手机/平板版 `com.planyourtv.phone` | 配置文件所有者（profile owner，Android 7.0+） | 基础防护：同样阻止普通卸载，但没有「默认桌面」等设备所有者能力；只在设备所有者确实设不上、且用户明确同意时使用 |

设备所有者和配置文件所有者都只能通过电脑上的 ADB 设置一次，并且都要求设备上没有任何账号。下面的步骤对电视版和手机/平板版都适用；手机/平板版先尝试设备所有者，失败后是否改试配置文件所有者由用户决定。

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
# 手机/平板版：设备所有者（完整防护，优先）
adb shell dpm set-device-owner --user 0 com.planyourtv.phone/app.orchard.tv.owner.OwnerAdminReceiver
# 手机/平板版：配置文件所有者（基础防护，仅当设备所有者设不上且用户明确同意）
adb shell dpm set-profile-owner --user 0 com.planyourtv.phone/app.orchard.tv.owner.OwnerAdminReceiver
```

设备所有者成功时输出 `Success: Device owner set to package ComponentInfo{...}`，配置文件所有者成功时输出 `Success: Profile owner set to package ComponentInfo{...}`。

**失败即停，尤其是账号冲突**：如果输出包含 `Not allowed to set the device owner/profile owner because there are already some accounts on the device`，说明账号冲突还没有解决：立即停止，不要重试、不要删除账号、也不要改跑另一条设置命令；按第 1 步要求用户自行解决账号后，等用户再次明确要求重试。其他失败输出同样原样贴给用户并停止，不要循环重试；是否改试配置文件所有者由用户决定。

4. 验收：

```bash
adb shell dpm list-owners
```

确认列出的是刚设置的包和 `OwnerAdminReceiver`。再请用户打开本应用的「控制中心 → 防卸载」核对：设备所有者显示「完整防护」；手机/平板版设为设备所有者时还会出现「默认桌面」开关；配置文件所有者显示「基础防护」。两边不一致时把原始输出都给用户，不要谎报成功。

5. 退出由用户在应用内完成：「控制中心 → 防卸载 → 退出防卸载」，连续确认两次。退出后才能普通卸载本应用。**不要**由助手直接执行 `clearDeviceOwnerApp` 等命令，除非用户明确要求并理解后果。

在声明了电话功能却没有电话服务的设备上（常见于部分电视），设备所有者无法在机内退出，只能重置系统；开启前必须先向用户说明。设备所有者不能从应用内部授予；本应用内的「防卸载」页只显示状态、开关和账号入口，不显示 ADB 命令。

## 6. 启动并编译

```bash
adb shell am start -W -n com.planyourtv.tv/app.orchard.tv.MainActivity
sleep 5
adb shell cmd package compile -m speed -f com.planyourtv.tv
```

最后一条让应用在电视上更流畅，可能要几十秒。不要跳过。

## 7. 设为默认桌面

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

原样运行并贴出输出：

```bash
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys window | grep mCurrentFocus
adb shell dumpsys package com.planyourtv.tv | grep versionName
```

Windows 上把 `grep` 换成 `findstr`。

检查：

- `resolve-activity` 返回的桌面是 `com.planyourtv.tv/...`，或用户实际选择的其他桌面（如果是 guard 版本，可能仍显示原桌面，需要 Home Guard 接管）。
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
- **远程管理入口找不到**：社区构建默认关闭并隐藏远程管理（官方托管版可在手机端开通），这是预期行为；本地模式功能完整。
- **无法打开手机设置页**：确认手机和电视在同一 Wi-Fi，且 PlanYourTV 正在运行；页面只监听局域网，不要做端口转发。

## 12. 不要做的事

- 推荐通过电脑安装；其他安装方式不禁止，本项目未逐一验证。
- 下载 PlanYourTV APK 时优先使用 Gitee Release（国内速度更快）；Gitee 不可用时再用官网或 GitHub。
- 不要卸载、停用或恢复出厂设置任何系统应用。唯一例外是「可选：禁用语音助手（电视 / 手机 / 平板）」中经用户明确同意、由 `policy-assistant` 脚本处理的已验证机型。
- 不要删除电视上不属于本次安装的文件。
- 不要把 5555 端口暴露到公网。
- 不要在未征得用户同意时重启电视。
- 不要把用户的 PIN、恢复码、电视 IP 或家庭信息写进报告、日志或公开 Issue。
