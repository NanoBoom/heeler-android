# Heeler 安卓版：上手指南

自用构建，安卓 9 及以上、arm64 手机。App 直接通过 SSH 连你的电脑，不经过任何服务器。界面文字沿用 iOS 版的英文措辞，下文按钮名称照原样写出。

## 1. 安装

APK 从 GitHub 的 Releases 页下载最新的 `android-v*` 版本：<https://github.com/chenqihao91/heeler-android/releases>。也可以自己构建：`android/scripts/build-app.sh release`。

任选一种方式安装：

- **数据线或无线调试**：`adb install -r Heeler-Android-<版本>.apk`（加 `-r` 覆盖安装，主机和设置都会保留）
- **直接传到手机**：用微信、网盘等把 APK 发到手机，点开安装，按提示允许"安装未知来源应用"。

## 2. 电脑端准备

1. **打开 SSH 服务**
   - macOS：系统设置 → 通用 → 共享 → 远程登录。
   - Linux：`sudo apt install openssh-server && sudo systemctl enable --now ssh`
2. **让 Agent 跑在下面任意一种后端里**（三种都在测试主机上用这个 APK 完整走通过）：
   - **tmux 3.3+**：在 tmux 里启动 Claude Code 等 Agent 即可。
   - **Herdr TUI**：另外运行一次 `herdr integration install claude`（用 `herdr integration status` 确认），然后再启动 Claude Code。不装这个，Chat 会一直显示等待对话；Agent 列表、状态和终端不受影响。
   - **Herdr Core**：直接可用。
3. **确保手机能连到电脑**
   - 同一个 Wi-Fi 下，用电脑的局域网 IP。
   - 不在同一网络时，用 App 内置的 Tailscale：不用装 Tailscale App，也不占手机的 VPN（见第 4 节）。电脑上照常装好 Tailscale 并登录同一个账号。
   - 也可以继续用 ZeroTier、EasyTier 等组网软件的官方 App，填电脑在组网里的地址。

## 3. 添加主机

1. 在 **Hosts** 页点 **Add Host**，填写 **Address** 和 **User**。SSH 端口不是 22 时，点 **More Options** 改 **Port**。
2. **Authentication** 选一种：
   - **Password**：填写登录密码。
   - **Device Key**：点 **Copy authorized_keys Line**，把复制到的内容追加到电脑的 `~/.ssh/authorized_keys`，之后就不用密码了。
   - **RSA Key**：只认 RSA 密钥的电脑用它，同样把 **Copy RSA Public Key** 复制的公钥登记到电脑上。
3. 点 **Connect**。第一次连接时会显示电脑的主机密钥指纹（**Trust this Host?**），确认无误后点 **Trust and Continue**。
4. App 会列出电脑上找到的后端（tmux、Herdr 等），保存即可。

主机和信任过的指纹会保存在手机上，App 被系统杀掉后重新打开也还在（已实测）。以后如果电脑的主机密钥变了，主机详情页会提示密钥变了，核对无误后点 **Trust New Host Key**。

## 4. 内置 Tailscale

1. 在 **Hosts** 页点右上角的齿轮（**Settings**），进入 **Overlay Networks**，点 **+**。
2. 给手机起一个设备名。**Advanced** 留空，就是用 Tailscale 官方服务器；自建的 Headscale 填在这里。
3. 点 **Continue to Sign In**，浏览器会打开 Tailscale 登录页。登录并批准这台设备后回到 Heeler，网络显示 **Connected**。
   - 也可以在 **Advanced** 里填一个 auth key（`tskey-auth-…`），再点 **Add and Connect**。
   - 登录链接也会以文字显示，可以复制到别的设备上登录。
4. 网络连上后，下面的 **Machines** 会列出 tailnet 里的机器。点电脑那一行的 **Add**，会打开 Add Host，地址和网络已经填好，只需填 **User** 和登录方式，再点 **Connect**。

以后连这台主机都走 tailnet，不需要手机和电脑在同一个 Wi-Fi 下。

## 5. 日常使用

- **Agents 页**：所有主机上的 Agent，被阻塞（需要你处理）的排在最前面。下拉可以刷新、重连。
- **终端**：点进 Agent 就是它的真实终端，配色、字体（JetBrains Mono）和闪烁的方块光标与 iOS 版默认一致，跟随系统的浅色和深色。下方一排扩展键，前面和 iOS 版相同：Esc、Tab、⇧Tab、↑、↓、←、→、Backspace；往左滑还有 Ctrl、Alt、Home、End、PgUp、PgDn、/；Enter 固定在最右。双指缩放可以调整字号。
- **Terminals 页**：看普通 shell，也可以点 **New Terminal** 新开一个。
- **Hosts 页**：每台主机显示它的服务器和 CPU、内存、磁盘占用，超过 80% 变橙、超过 90% 变红；上次打开后新发现的服务器用虚线框标出。左上角的上下箭头按钮可以排序（**Sort Hosts**）。
- **长按和滑动**：和 iOS 版一样，Agent、终端和主机的行都可以长按出菜单（置顶、重命名、复制路径、关闭、编辑、删除等），向左滑出关闭或删除，Agent 向右滑出置顶。关闭和删除前都会先确认。
- **Chat**：在终端右上角点 **Show Chat**。可以看完整对话、发消息；Agent 被阻塞等你确认时，输入框的位置会变成选项卡片，直接点选即可。
- **Usage 页**：Claude Code、Codex、Antigravity 的用量上限和重置时间，近 30 天的 token 用量和估算费用，按天的图表和日历。可以切换看全部主机或某一台。
  - 数据从电脑上读：Herdr TUI 要装 Heeler 插件；Herdr Core（Herdr 桌面版）和 tmux 要装 **Host Helper**。
  - 安装 Host Helper：电脑上要有 Node.js 20 或更新版本。在 **Hosts** 页点进主机，点 **Host Helper** 一行（Usage 里的 "Usage needs the Host Helper" 提示也可以直接点进来），在 **Files This Writes** 里可以先看它会写哪些文件，然后点 **Install**。Linux 上如果出现 **Systemd Linger**，点 **Turn On Linger**。装好后这一行显示版本号，**Remove** 可以完整删掉。
  - Mac 重启后，要在 App 里打开一次这台主机的详情页，Host Helper 才会重新运行。
  - Claude Code 的用量上限默认关闭：点 Usage Limits 旁的 **Details**，再点 **Usage Settings**，为这台主机打开 **Claude Code limits**。

## 6. 目前的限制

- **没有推送**：App 离开屏幕 15 秒后会断开连接，回到前台时自动重连。
- 不支持键盘交互式的二次验证登录（2FA）。
- Chat 还不能发图片，也没有语音输入。
- 内置 Tailscale 只在自建的 Headscale 上测过，还没连过 Tailscale 官方服务器，也没在真机上测过。
- Host Helper 只在 Linux（systemd）测试机上装过；Mac 上的安装（LaunchAgent）还没测过。
- Rex 后端没有测试过。
- 代码改动、文件浏览、GitHub、端口预览、小组件都还没有做。
- 字号调整不会被记住；新开终端的标题要重新进入后才会更新。

## 7. 出问题时

用数据线连上电脑，运行 `adb logcat | grep -i heeler` 抓一段日志发给我。
