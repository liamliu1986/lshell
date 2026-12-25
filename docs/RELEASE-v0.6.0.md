# Smartchat Term / SCterm v0.6.0 发布说明

发布日期：2026-12-24

## 本次重点

v0.6.0 完成从旧技术标识 **Lshell / lshell** 到 **Smartchat Term / SCterm / scterm** 的全量迁移，同时保留旧数据、旧导出文件、旧更新资产和旧环境变量的兼容路径。

本版本继续保持本地优先：连接、密码、私钥口令、API Key、模型配置、审计记录均保存在本机；AI 命令仍必须经过风险卡片、人工批准和会话绑定，L4 命令仍需二次确认。

## Windows 桌面端

- Java 包名迁移为 `com.scterm`，主类为 `com.scterm.SctermApplication`，可执行文件和 jar 分别为 `Scterm.exe`、`scterm.jar`。
- 新默认数据目录为 `%USERPROFILE%\.scterm`，配置文件为 `scterm.json`。
- 首次启动时，如果存在旧目录 `%USERPROFILE%\.lshell`，会把以下关键数据复制到新目录：
  - `lshell.json` → `scterm.json`
  - `master.key`
  - `known_hosts`
  - `audit/` 审计文件
- 迁移只复制、不删除旧目录，便于回退或备份。
- 新配置优先使用 `SCTERM_DATA_DIR`、`SCTERM_CONNECT_TIMEOUT_MS`、`SCTERM_EXEC_TIMEOUT_SECONDS` 及 `scterm.*` 系统属性；未设置时继续回退读取 `LSHELL_*`、`lshell.*`。
- Windows 安装器沿用原 AppId，支持从 0.4.x / 0.5.x 原地升级。
  - 全新安装默认目录为 `%LOCALAPPDATA%\Programs\Scterm`。
  - 同 AppId 升级时，Inno Setup 可能继续使用注册表记录的旧目录（通常为 `%LOCALAPPDATA%\Programs\Lshell`）；这是正常现象。
  - 安装前会清理旧 `app/`、`runtime/`、`Lshell.exe`、旧快捷方式，再放入新的 `Scterm.exe` 和 `scterm.jar`。
- 发布资产：
  - `Scterm-Setup-0.6.0.exe`：新主安装包。
  - `Lshell-Setup-0.6.0.exe`：与主安装包字节完全一致的旧文件名别名，供已安装的 0.4.x / 0.5.x 内置更新器识别和下载。

## Android 端

- 新 `applicationId` / namespace 为 `com.scterm.android`，版本为 `0.6.0` / versionCode `26`。
- 应用显示名仍为 **Smartchat Term**。
- APK 继续使用原 release 签名证书，签名 SHA-256 保持为：

```text
6d764229f2759fe293b84fcc65dd4dd6c0ff16e30cb20b099bf8c34046d119bc
```

### 重要：不能直接覆盖旧 Android 应用

由于包名从 `com.lshell.android` 改为 `com.scterm.android`，Android 系统会把新版视为一个**新应用**，不能直接覆盖安装旧版；新版也受沙箱限制，不能读取 `/data/data/com.lshell.android` 中的私有数据。

推荐迁移步骤：

1. 在旧版 `com.lshell.android` 中使用「导出」生成连接文件；
2. 将导出文件保存到系统下载目录或其他可访问位置；
3. 安装 `Scterm-Android-0.6.0.apk`；
4. 在新版 `com.scterm.android` 中使用「导入」恢复连接；
5. 确认连接、模型配置和 AI 功能正常后，再决定是否保留或卸载旧版。

新版可以与旧版共存。旧 `lshell-connections` 导出格式仍可导入；新版导出使用 `scterm-connections` 格式。Android 10 及以上版本的连接导出和 Markdown 导出统一保存到公共 `下载/Scterm/`（`Download/Scterm`）目录；Android 8/9 继续使用系统保存对话框。

本版本不提供 `Lshell-Android-0.6.0.apk` 别名，避免把跨包新应用安装误解为普通覆盖升级。

## 连接导入 / 导出兼容

- 新导出格式 ID：`scterm-connections`
- 同时接受旧格式 ID：`lshell-connections`
- 加密导出、AES-256-GCM、PBKDF2-HMAC-SHA256、目录层级、重复连接跳过等行为保持不变。

## 更新器兼容

- 新版更新器同时识别 `Scterm-Setup-*` / `Scterm-Android-*` 与历史 `Lshell-Setup-*` / `Lshell-Android-*` 资产。
- 当 Release 中同时存在新旧名称资产时，优先选择 `Scterm-*`。
- GitHub 仓库已迁移为 <https://github.com/liamliu1986/scterm>；旧仓库地址会由 GitHub 重定向。

## 安全与操作边界

- AI 不会绕过风险卡片和人工批准自动执行命令；L4 二次确认仍然有效。
- 不向华为 VRP / H3C Comware 等交互 Shell 注入 `echo`、`printf`、`$?` 等 Linux 包装语法。
- 取消等待 AI 或等待审批只取消本地等待，不会伪造远程进程终止；远程命令一旦进入执行状态，仍可能继续运行。
- 审计日志不记录远程 stdout/stderr 正文或设备敏感输出，只记录输出长度、截断状态和审计所需元数据。

## 校验信息

发布后请以 Release 页面回读的文件大小和 SHA-256 为准。本草稿中的本地构建哈希将在发布前填入并再次核对：

```text
Scterm-Setup-0.6.0.exe          SHA-256: c8c8b277abb450ff7dd581022d40c6b30b70101cd626871dc9cc8503da516aba
                                大小: 28,870,120 字节
Lshell-Setup-0.6.0.exe          与 Scterm-Setup-0.6.0.exe 字节完全一致（同 SHA-256、同大小）
Scterm-Android-0.6.0.apk        SHA-256: b4f90ae10473b5ddf70501a98ddf5d8ef430cc98c1ed2a1ebe24469943ce65c9
                                大小: 4,164,082 字节
Scterm-Ubuntu-0.6.0-amd64.deb   SHA-256: 174736482552bdbcbc03652c06018b846eb5d9c419c36cb0dde9be839b5c44cd
                                大小: 9,554,898 字节
```

### Ubuntu / Debian 安装

```bash
sudo apt install ./Scterm-Ubuntu-0.6.0-amd64.deb
```

该包适用于 Ubuntu 24.04 amd64，依赖 OpenJDK 21 JRE；安装后可从应用菜单启动 **Smartchat Term**，或运行 `scterm`。已在 Ubuntu 24.04 WSL 中完成真实安装、文件校验、卸载与 purge 验证。

> Windows/Android 资产已完成发布后下载回读。Ubuntu `.deb` 为后续补充资产，上传后同样需要从 Release 下载并核对 SHA-256。
