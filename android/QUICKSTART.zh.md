# Heeler 安卓版：上手指南

自用构建，安卓 9 及以上、arm64 手机。App 直接通过 SSH 连你的电脑，不经过任何服务器。界面文字沿用 iOS 版的英文措辞，下文按钮名称照原样写出。

## 1. 安装

APK 在项目根目录：`Heeler-Android-0.1.apk`（约 104 MB，v2 签名；重新构建用 `android/scripts/build-app.sh release`）。

任选一种方式：

- **数据线或无线调试**：`adb install -r Heeler-Android-0.1.apk`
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
   - 不在同一网络时，在手机上装 Tailscale（或 ZeroTier、EasyTier）的官方 App，用电脑在组网里的地址连接。

## 3. 添加主机

1. 在 **Hosts** 页点 **Add Host**，填写 **Address**、**Port**（默认 22）和 **User**。
2. **Authentication** 二选一：
   - **Password**：填写登录密码。
   - **Device Key**：进入 Device Key 页面，点 **Copy authorized_keys Line**，把复制到的内容追加到电脑的 `~/.ssh/authorized_keys`，之后就不用密码了。
3. 点 **Connect**。第一次连接时会显示电脑的主机密钥指纹（**Trust this Host?**），确认无误后点 **Trust and Continue**。
4. App 会列出电脑上找到的后端（tmux、Herdr 等），保存即可。

主机和信任过的指纹会保存在手机上，App 被系统杀掉后重新打开也还在（已实测）。以后如果电脑的主机密钥变了，App 会要求你重新确认（**Trust New Key**）。

## 4. 日常使用

- **Agents 页**：所有主机上的 Agent，被阻塞（需要你处理）的排在最前面。下拉可以刷新、重连。
- **终端**：点进 Agent 就是它的真实终端。下方两排扩展键：ESC、⇧TAB、HOME、↑、END、PGUP 和 TAB、CTRL、ALT、←、↓、→、PGDN。双指缩放可以调整字号。
- **Terminals 页**：看普通 shell，也可以点 **New Terminal** 新开一个。
- **Chat**：在终端右上角点 **Show Chat**。可以看完整对话、发消息；Agent 被阻塞等你确认时，输入框的位置会变成选项卡片，直接点选即可。

## 5. 目前的限制

- **没有推送**：App 离开屏幕 15 秒后会断开连接，回到前台时自动重连。
- 不支持键盘交互式的二次验证登录（2FA）。
- Chat 的显示比较朴素：Markdown 没有行内样式，工具调用不折叠；只支持单选式的确认，不支持多选或自由填写的提问，也不能发图片。
- Rex 后端没有测试过。
- 用量、代码改动、文件浏览、GitHub、语音输入、端口预览、小组件都还没有做。
- 字号调整不会被记住；新开终端的标题要重新进入后才会更新。

## 6. 出问题时

用数据线连上电脑，运行 `adb logcat | grep -i heeler` 抓一段日志发给我。
