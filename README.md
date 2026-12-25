# Smartchat Term（SCterm）

<p align="center">
  <strong>一个本地优先的 SSH 工作台，把终端、文件管理、资源看板和可控的 AI 运维助手放在一起。</strong>
</p>

<p align="center">
  <a href="https://github.com/liamliu1986/scterm/releases/latest"><strong>下载最新版</strong></a>
  · <a href="docs/GUIDE.md">完整使用指南</a>
  · <a href="docs/RELEASE-v0.6.2.md">v0.6.2 发布说明</a>
  · <a href="#开发与构建">开发构建</a>
</p>

![AI 多主机会话：保存连接目标、命令审批卡片、风险提示、单次超时与按需连接](docs/images/ai-multi-host.png)

---

## 这是什么？

Smartchat Term（简称 **SCterm**，原项目名 **Lshell**）是一个面向日常服务器运维的桌面与移动工作台：

- 用树形目录管理 SSH 连接；
- 在多标签终端中直接操作远程 Shell；
- 通过 SFTP 上传、下载和预览文件；
- 实时查看 CPU、内存、网络和磁盘；
- 让 AI 帮你分析问题、生成命令；
- **所有 AI 命令都必须经过风险卡片和人工批准后才能执行。**

项目不依赖自建后端，连接配置、密码、私钥口令、API Key 和审计记录均保存在本机或应用私有目录中。

| 平台 | 当前形态 | 下载资产 |
| --- | --- | --- |
| Windows | Java 21 + Swing 桌面应用，安装包内置运行时 | `Scterm-Setup-<版本>.exe` |
| Ubuntu / Debian | 标准 `.deb` 安装包，通过系统包管理器管理依赖 | `Scterm-Ubuntu-<版本>-amd64.deb` |
| Android | 原生 WebView 外壳 + xterm.js + 共享核心服务 | `Scterm-Android-<版本>.apk` |
| macOS / 其他 Linux | 可从源码构建可执行 JAR | `target/scterm.jar` |

> 当前稳定版本：**v0.6.2**。v0.6.0 的 Release 中保留了 `Lshell-Setup-0.6.0.exe` 过渡别名；**后续版本不再生成或发布新的 `Lshell-*` 安装包**。历史 Release 中的旧资产继续保留可下载。

---

## 三分钟快速开始

### 1. 下载安装

打开 GitHub Releases：

<https://github.com/liamliu1986/scterm/releases/latest>

- **Windows**：下载 `Scterm-Setup-0.6.2.exe`，双击按中文向导安装。按当前用户安装，通常不需要管理员权限，也无需单独安装 Java。
- **Android**：下载 `Scterm-Android-0.6.2.apk`，允许安装未知来源应用后安装，支持 Android 8.0（API 26）及以上。
- **Ubuntu / Debian**：当前可从源码构建 `Scterm-Ubuntu-0.6.2-amd64.deb`，然后执行：

  ```bash
  sudo apt install ./Scterm-Ubuntu-0.6.2-amd64.deb
  ```

  安装后可从应用菜单启动 **SCterm**，或在终端运行 `scterm`。包依赖 Ubuntu 24.04 提供的 OpenJDK 21 JRE；`apt` 会自动安装缺失依赖。

### 2. 新建 SSH 连接

点击 **新建连接**，填写：

- 连接名称；
- 主机地址、端口（留空默认 `22`）；
- 用户名；
- 密码或私钥认证信息；
- 可选的多级目录，例如 `生产环境/电商/Web`。

保存并连接后，会打开终端标签页。

### 3. 配置 AI 模型（可选）

在 **模型与路由设置 → 模型供应商** 中添加 OpenAI 兼容服务或 Anthropic 服务，例如：

- 本地 Ollama：`http://<主机>:11434/v1`，API Key 可留空；
- DeepSeek、OpenAI、OpenRouter、通义千问、智谱 GLM、Kimi 等；
- Anthropic Claude 或兼容网关。

保存后可点击 **测试连接** 和 **获取模型**，再到 **路由设置** 中选择对话模型与命令补全模型。

### 4. 开始使用 AI 助手

在右侧 AI 面板中用 `@连接名` 或目标按钮选择服务器；`@` 列表同时支持已连接会话和已保存但未打开的连接，发送消息或批准命令时才按需建立 SSH 会话。

AI 只能提出命令卡片：

1. 查看命令、目标主机和风险提示；
2. 点击 **执行** 后才会通过对应 SSH 会话运行；
3. 也可以 **拒绝**，并把结果反馈给 AI；
4. 命令输出和退出码会返回给 AI 继续分析。

> **安全边界：** 自定义提示词不能绕过风险检查和人工审批。点击“取消”只会结束本地等待，不能伪造远程进程已经终止；如果命令已开始执行，远程命令可能仍在运行。

---

## 主要功能

### SSH 连接与目录管理

- 支持密码认证、私钥认证和私钥口令；
- 支持多级连接目录、搜索、折叠和拖拽式整理；
- 删除目录时，其中的连接会移动到上级目录，不会直接删除；
- 支持 `known_hosts` 首次信任和严格校验；
- 主机密钥发生变化时始终拒绝连接。

### 连接备份与迁移

- 新版导出格式：`scterm-connections` v1；
- 可导入旧版格式：`lshell-connections` v1；
- 支持目录层级、中文目录名和重复连接自动跳过；
- 勾选敏感信息后，密码和私钥口令使用 **AES-256-GCM + PBKDF2-HMAC-SHA256（210,000 次迭代）** 加密写入导出文件；
- 桌面端与 Android 端均支持导入、导出。

Android 10 及以上版本，导出文件默认保存到公共目录：

```text
下载/Scterm/
Download/Scterm/
```

Android 8/9 继续通过系统保存对话框选择位置；导入统一使用系统文件选择器。

### 交互式终端

- 多标签终端、会话状态显示和断线重连；
- 桌面端基于 JediTerm，Android 端使用 xterm.js；
- 内置 JetBrainsMono Nerd Font Mono，无需单独安装字体；
- 支持 `Ctrl + 滚轮` 缩放字体，终端行列会自动适配；
- 终端内 AI 补全最多给出 10 个候选及简短中文说明；
- 支持华为 VRP、H3C Comware 和 Cisco 风格交换机提示符，并按设备 CLI 方言生成候选；
- 补全内容只会填入命令行，不会自动执行。

### 资源看板与 SFTP

连接服务器后可以使用：

- CPU、负载、内存、Swap；
- 网络实时速率与累计流量；
- 根目录和挂载点磁盘使用率；
- 远程目录浏览、新建路径跳转、刷新；
- 文本与图片预览；
- 多文件上传、下载、进度显示和同名覆盖确认；
- AI 代码块或本地脚本可先预览目标目录、大小、SHA-256、冲突策略和执行位，再上传到指定远程目录；
- “只上传”和“上传后执行”分离授权，执行前仍需经过风险卡片和人工批准。

资源采集使用只读命令，不会干扰交互式 Shell。

### AI 助手与命令审计

- 支持 OpenAI 兼容接口和 Anthropic Messages API；
- 支持多供应商、模型获取、对话模型和补全模型路由；
- 每个连接独立维护目标上下文，支持未打开连接的 `@` 选择与按需连接，避免跨服务器串会话；
- 支持复制回复、命令、执行结果和导出 Markdown；
- 支持全局 AI 补充规则和连接级规则；
- 桌面端提供命令与脚本上传审计日志，可按连接、时间、风险、状态、事件类型和关键词筛选；
- 上传审计与后续执行审计使用同一关联 ID，便于追踪“哪个脚本被谁上传、是否另行批准执行”；
- 审计只记录输出长度、截断状态和必要元数据，不额外保存远程输出正文。

### 自动更新

- Windows 下载完成后校验 SHA-256，再启动安装向导；
- Android 下载完成后调起系统安装器；
- 直连 GitHub 较慢时可按配置尝试备用下载线路；
- 更新器同时识别 `Scterm-*` 与历史 `Lshell-*` 资产，新资产优先。

---

## 从旧版迁移

### Windows：可以原地升级

v0.6.0 沿用原 Windows AppId，可从 0.4.x / 0.5.x 升级：

- 程序入口更新为 `Scterm.exe`；
- 旧 `Lshell.exe`、旧 JAR、旧运行时和旧快捷方式会被清理；
- 同 AppId 升级时，安装目录可能仍显示为 `Programs\Lshell`，这是 Inno Setup 沿用注册表旧目录导致的正常现象；
- 全新安装默认使用 `%LOCALAPPDATA%\Programs\Scterm`；
- 卸载程序不会删除 `~/.scterm` 中的个人数据。

桌面端首次启动时，如果存在旧目录 `~/.lshell`，会把配置、主密钥、`known_hosts` 和审计文件复制到 `~/.scterm`。**旧目录只复制、不删除。**

> 后续 Release 不再上传新的 `Lshell-Setup-*` 包。若 0.4.x / 0.5.x 的应用内更新无法发现最新版，请直接在 Releases 页面下载最新 `Scterm-Setup-<版本>.exe` 手动安装；v0.6.0 的旧名过渡资产和更早历史 Release 不会被删除。

### Android：新包是另一个应用，需要导出/导入

v0.6.0 的 Android 包名为：

```text
com.scterm.android
```

旧版包名为：

```text
com.lshell.android
```

因此不能直接覆盖安装，也不能读取旧应用私有目录。推荐迁移方式：

1. 在旧版中导出连接；
2. 保存 `lshell-connections` 或新版导出文件；
3. 安装 `Scterm-Android-0.6.2.apk`；
4. 在新版中导入连接；
5. 确认可用后再决定是否保留或卸载旧版。

两个应用可以暂时共存。

---

## 数据目录与配置

### 桌面端数据位置

默认数据目录：

```text
~/.scterm/
```

常见文件：

| 文件 | 说明 |
| --- | --- |
| `scterm.json` | 连接、供应商、模型路由等配置 |
| `master.key` | 本机随机主密钥，用于加解密保存的凭据 |
| `known_hosts` | 已信任的 SSH 主机密钥 |
| `audit/command-audit.jsonl` | AI 命令审计记录 |

密码、私钥口令和 API Key 以 `enc:v1:<Base64>` 形式加密保存。**请勿泄露或删除 `master.key`**；主密钥丢失后，已保存的敏感字段需要重新填写。

### 兼容配置项

新配置优先使用 `SCTERM_*` / `scterm.*`，同时兼容旧的 `LSHELL_*` / `lshell.*`。

| 系统属性 | 环境变量 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `scterm.dataDir` | `SCTERM_DATA_DIR` | `~/.scterm` | 本地数据目录 |
| `scterm.connectTimeoutMs` | `SCTERM_CONNECT_TIMEOUT_MS` | `12000` | SSH 连接超时（毫秒） |
| `scterm.execDefaultTimeoutSeconds` | `SCTERM_EXEC_TIMEOUT_SECONDS` | `60` | AI 批准命令的默认执行超时；审批卡片可按单次命令改为 1–300 秒 |
| `scterm.aiMaxToolRounds` | `SCTERM_AI_MAX_TOOL_ROUNDS` | `50` | 单会话自动工具循环上限，生效范围 `10–100` |
| `scterm.updateMirror` | — | 内置镜像列表 | 更新包备用下载前缀，逗号分隔 |
| `scterm.updateApiUrl` | — | GitHub Releases API | 测试或自建更新检查地址 |

示例：使用独立数据目录启动，避免影响日常配置。

```powershell
$env:SCTERM_DATA_DIR = "D:\scterm-data"
java -Dfile.encoding=UTF-8 -jar target\scterm.jar
```

---

## 开发与构建

### 环境要求

- **JDK 21**（桌面端构建和运行）
- Windows 安装包构建还需要 **Inno Setup 6**
- Android 构建需要 **JDK 17+**、Android SDK Platform 35 和 Build Tools 35.0.0
- 一个可用的 SSH 服务器
- AI 功能为可选项，可使用 OpenAI 兼容服务、Anthropic API 或本地模型

项目自带 Maven Wrapper，不需要单独安装 Maven。

### 桌面端运行与测试

Windows PowerShell：

```powershell
# 运行全部测试
.\mvnw.cmd test

# 打包可执行 JAR
.\mvnw.cmd package

# 启动
java -jar target\scterm.jar
```

macOS / Linux：

```bash
./mvnw test
./mvnw package
java -jar target/scterm.jar
```

打包产物：

```text
target/scterm.jar
```

### Windows 安装包

```powershell
.\installer\build-installer.ps1
```

脚本会构建 JAR、通过 `jpackage` 生成内置 Java 运行时的应用镜像，再调用 Inno Setup 输出到 `dist/`：

```text
dist\Scterm-Setup-0.6.2.exe
```

后续版本默认只生成 `Scterm-Setup-<版本>.exe`。如需为旧版更新器临时本地构建同内容别名，可执行：

```powershell
.\installer\build-installer.ps1 -IncludeLegacyAlias
```

### Ubuntu / Debian DEB 包

在 Windows 上可通过本机 WSL 的 `Ubuntu-24.04` 发行版构建（无需在 Windows 安装额外 Linux 工具）：

```powershell
# 若 target/scterm.jar 已是最新，可加 -SkipJar
powershell -NoProfile -ExecutionPolicy Bypass -File .\packaging\linux\build-deb.ps1
```

也可以在 Ubuntu / Debian 主机上直接构建：

```bash
./mvnw -DskipTests package
./packaging/linux/build-deb.sh
```

产物：

```text
dist/Scterm-Ubuntu-0.6.2-amd64.deb
```

安装与卸载：

```bash
sudo apt install ./dist/Scterm-Ubuntu-0.6.2-amd64.deb
sudo apt remove scterm
```

包内容包括：

- `/opt/scterm/scterm.jar`
- `/usr/bin/scterm` 启动器（优先使用 `JAVA_HOME`，其次使用系统 Java 21）
- `/usr/share/applications/scterm.desktop`
- `/usr/share/icons/hicolor/256x256/apps/scterm.png`

> 当前 `.deb` 采用系统 Java 依赖，而不是把完整 JRE 塞进安装包，因此体积约 9.6 MB；Ubuntu 24.04 可直接通过 `apt` 解析 `openjdk-21-jre` 依赖。

### Android APK

```powershell
.\android\build-apk.ps1
```

输出：

```text
dist\Scterm-Android-0.6.2.apk
```

构建脚本会通过 `ANDROID_HOME` 或 `android/local.properties` 查找 Android SDK。正式发布必须持续使用同一签名密钥；可用 `SCTERM_KEYSTORE`、`SCTERM_KEYSTORE_PASSWORD`、`SCTERM_KEY_ALIAS` 和 `SCTERM_KEY_PASSWORD` 覆盖签名配置。使用 `-Debug` 可构建调试 APK。

### 测试范围

桌面端测试覆盖：

- AES-256-GCM 凭据加密与主密钥；
- 连接校验、密码更新语义与回滚；
- 新旧连接格式导入导出；
- `LSHELL_*` 配置和 `~/.lshell` 数据迁移；
- 模型供应商、路由和错误处理；
- `known_hosts` 主机密钥策略；
- AI 补全后处理、Shell 输出过滤、退出码和超时截断；
- OpenAI 兼容客户端、Anthropic 客户端和 AI 服务流程。

Android 端还包含 `android/test/*.test.cjs` 回归测试，覆盖聊天历史、输入交互、风险卡片、目录展开和 Markdown 代码围栏。

---

## 文档

- [完整使用指南](docs/GUIDE.md)：模型配置、界面说明、SFTP、看板、FAQ 和故障排查；
- [v0.6.2 发布说明](docs/RELEASE-v0.6.2.md)：脚本定向上传、上传/执行审计关联、Android 上传后审批与交换机 CLI 补全；
- [v0.6.1 发布说明](docs/RELEASE-v0.6.1.md)：知了品牌图标、AI 按需连接、审批超时与工具循环保护；
- [v0.6.0 发布说明](docs/RELEASE-v0.6.0.md)：品牌迁移、兼容策略、校验值和升级说明；
- [AI 多连接运维工作台开发计划](docs/AI-MULTI-HOST-PLAN.md)：后续设计与开发规划；
- [第三方组件许可](THIRD-PARTY-NOTICES.md)：依赖和字体许可声明。

旧版演示视频仍可在早期 Release 中查看：

- `Lshell-v0.1.6-tutorial.mp4`
- `Lshell-v0.1.6-full-guide.mp4`

---

## 安全说明

SCterm 的设计原则是：

1. **本地优先**：凭据、配置、聊天和审计数据不经过项目运营方服务器；
2. **人工批准**：AI 生成的命令必须由用户明确批准；
3. **目标明确**：命令绑定到用户选择的 SSH 会话，避免误发到其他主机；
4. **风险可见**：执行前展示命令、目标和风险信息；
5. **输出可控**：审计不记录远程输出正文，大输出只保留实际接收内容和截断标记；
6. **兼容但不破坏旧数据**：旧目录、旧环境变量、旧导出格式、旧更新资产和旧 JS 桥名保留迁移或回退路径。

对于华为 VRP、H3C Comware 等网络设备交互 Shell，应用不会注入 `echo`、`printf`、`$?` 等 Linux 包装语法；只读命令验证仍建议先在测试设备或维护窗口中由人工确认。

---

## 开源许可

本项目以 **MIT + NO CLAUDE License（MITNC-1.0）** 发布，完整文本见 [LICENSE](LICENSE)。

该许可在 MIT 基础上包含对 Anthropic 及其关联方的特定排除条款。第三方组件和 JetBrainsMono Nerd Font 等资源遵循各自许可，详见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。

贡献代码即表示同意以相同许可协议贡献。
