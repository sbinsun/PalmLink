<h1 align="center">PalmLink</h1>

<p align="center">用一部 Android 手机查看和操作另一部手机，每次连接都由共享端确认。</p>
<p align="center">
  <a href="https://github.com/sbinsun/PalmLink/releases/download/v0.2.1/PalmLink.apk"><strong>下载 Android 测试版 v0.2.1 · 64.7 MiB</strong></a>
  &nbsp; · &nbsp; <a href="https://github.com/sbinsun/PalmLink/releases/tag/v0.2.1">版本说明与校验文件</a>
  &nbsp; · &nbsp; <a href="https://github.com/sbinsun/PalmLink/actions/workflows/android.yml">自动测试</a>
</p>

两台手机安装同一个 APK，可以互换角色。无需 Root、电脑或自建服务器。两端都要运行 [Tailscale](https://tailscale.com/download/android)，并接入同一私人网络。PalmLink 使用 WebRTC 传输画面。

> **安装前请确认**  
> 目前支持 Android 10 及以上。共享端需要有人在场，手动允许系统录屏和本次连接。暂不支持无人值守、远程解锁或 iOS。真实双机的跨网视频和触控仍待验证。

<p align="center">
  <img width="30%" alt="控制端，添加设备或临时连接" src="docs/images/devices.png" />
  <img width="30%" alt="共享端，展示配对二维码或一次性配对码" src="docs/images/pairing.png" />
  <img width="30%" alt="共享端深色模式，撤销操作权限或停止共享" src="docs/images/sharing.png" />
</p>
<p align="center"><sub>设备列表 · 等待配对 · 正在共享。图片由应用的 Compose 界面测试生成，设备、地址和配对码均为示例。</sub></p>

> **v0.2.1 已知问题**  
> 逐位输入配对码时，自动分组可能打乱字符顺序，即使界面显示 32 位也会配对失败。建议优先扫码，或使用「粘贴配对码」后核对内容。请勿公开配对码。

## 第一次连接

假设你想用手机 A 操作手机 B。A 是控制端，B 是共享端。第一次可以先只看画面，确认连接后再尝试操作。

| 步骤 | 在哪台手机 | 怎么做 |
| --- | --- | --- |
| 1 | 两台 | 安装上方 APK，打开 Tailscale，确认能在同一网络里看到对方。 |
| 2 | B · 共享端 | 打开「共享本机」，核对本机 Tailscale IPv4。如需远程操作，先点「前往系统授权」，启用「PalmLink 授权操作」。仅查看可以跳过这项授权。 |
| 3 | B · 共享端 | 点「开启共享」。如系统首次询问通知权限，允许后再点一次。按提示共享整个屏幕，点「显示配对二维码」。 |
| 4 | A · 控制端 | 点「连接临时设备」→「扫码填入配对信息」→ 核对地址 →「请求连接」。也可填写 B 的地址并粘贴一次性配对码。 |
| 5 | B · 共享端 | 核对来访地址，点「允许查看」。需要操作时再点「允许本次操作」。**手动切到希望展示的普通应用**，例如计算器。 |
| 6 | 任一端 | A 可以断开。B 可以点「降回仅查看」，或从应用、共享通知里停止共享。 |

常用设备可保存到「我的设备」。地址簿和连接记录保存在本机，不保存配对码。下次连接仍需新码和确认。

## 权限与隐私

- **相机**仅用于控制端扫码。拒绝后可继续手动配对。二维码包含当次连接信息，请勿公开。
- **通知和屏幕共享**用于共享端显示持续状态与停止入口、传送画面。应用不请求麦克风权限。共享前请收起敏感内容和私人通知。
- **无障碍服务**仅在需要远程点击、长按、滑动和导航时启用。请只对信任的设备开放操作权限，用完可在系统设置关闭服务。
- 共享端锁屏、方向变化、网络断开或控制端离开前台都可能结束会话。重新连接需再次确认。

## 连接排查

| 遇到的情况 | 可以先这样做 |
| --- | --- |
| 没有自动填入地址 | 在「我的设备」→「网络与连接」重新检查。确认两端 Tailscale 均已连接，使用共享端的 `100.64.x.x` 至 `100.127.x.x` 地址。仅填入地址无法代替 VPN 连接。 |
| 请求超时 | 配对码有效期为两分钟。重新开启共享，核对对端和网络访问规则。配对使用私网 TCP 38467，视频还需要双方可达的 WebRTC 网络路径。无需向公网开放端口。 |
| 连接后黑屏 | PalmLink 自身启用了屏幕保护。在 B 上切换到计算器等普通应用。受保护的应用可能不显示内容。 |
| 能看到，点不动 | 检查 B 是否已启用授权操作服务，并允许本次操作。如果之前没有启用，先停止共享，授权后再配对。 |
| 装过 0.2.0 内测版 | 公开测试版签名不同。先记下需要保留的设备信息，再卸载旧版。卸载会清除本地数据。 |

## 开发进度

当前下载链接指向 [v0.2.1](https://github.com/sbinsun/PalmLink/tree/v0.2.1)。主分支为 **0.2.2-dev**，修复了手动输入配对码错序和分组退格问题，增加了控制端首帧确认、共享端「返回本机桌面」入口和网络检查提示。网络预检失败后，配对框会保留当次输入。

开发版共享端需要控制端确认收到视频首帧。**请让两台设备使用同一版本**，旧控制端无法完成新版的首帧确认。收到帧也可能看到受保护的黑屏，请在共享端切换到允许展示的应用。

## 构建与验证

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.0。项目自带 Gradle Wrapper。

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug
```

调试包生成在 `app/build/outputs/apk/debug/app-debug.apk`。调试签名与公开测试版不同。

[工作流](.github/workflows/android.yml)分别检查主分支源码和发布页安装包。源码检查包括配对协议、会话终止、网络路径和 Compose 界面。模拟器检查公开 APK 的哈希、签名、安装、启动和拒绝相机权限等流程。

[双模拟器工作流](.github/workflows/pair.yml)从源码构建，启动两个独立的 Android 15 模拟器，通过仅支持这两个测试地址的隔离网络联调。测试工具位于 `tools/ci/pair`，不打入应用。流程检查逐字符输入、配对、系统录屏确认、视频首帧、返回桌面和停止共享。它不接入私人 Tailscale 网络，也不启用无障碍操作。

[开发版 188db93 的代码检查](https://github.com/sbinsun/PalmLink/actions/runs/51790935065)通过。[双模拟器复测](https://github.com/sbinsun/PalmLink/actions/runs/51790935041/attempts/2)中，两次配对都收到了视频首帧。共享端主动停止后，双方用新码重连成功。断开测试网络后，两端都退出了会话，共享服务也已停止。首次运行时测试工具未能读取完整配对码，复测使用相同源码。该结果只覆盖隔离环境的测试签名包，尚未验证发布签名包、真机手势或真实跨网连接。

<details>
<summary>核对 v0.2.1 安装包</summary>

文件名为 `PalmLink.apk`，大小为 67,874,080 字节。可对照 [SHA256SUMS](https://github.com/sbinsun/PalmLink/releases/download/v0.2.1/SHA256SUMS) 校验下载内容。

```text
690d64dea4bc048a14733a3c9758ef9fe737360c2d4d795726ed43a0aa013e8e
```

</details>

[反馈问题](https://github.com/sbinsun/PalmLink/issues/new)时，请提供应用版本、两端机型、系统版本、出现问题的步骤和提示文字。请隐去配对码、二维码、私人地址及屏幕内容。
