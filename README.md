# Smartchat Term（SCterm）

Smartchat Term（简称 **SCterm**，原项目名 Lshell）是一个基于 **Java 21 + Swing** 的桌面端（C/S 架构）SSH 工作台，集成了 SSH 连接管理、交互式终端、AI 助手（命令审批后执行）以及终端命令智能补全。所有数据与凭据都保存在本机，不依赖后端服务或浏览器。

> v0.6.0 起完成技术标识迁移：Java 包名改为 `com.scterm`，桌面数据目录默认使用 `~/.scterm`，环境变量和系统属性优先使用 `SCTERM_*` / `scterm.*`，可执行文件、安装目录和 Release 资产前缀改为 `Scterm`。桌面端保留旧 `LSHELL_*` / `lshell.*` 配置回退，并会在首次启动时把旧 `~/.lshell` 中的配置、主密钥、known_hosts 与审计文件复制到 `~/.scterm`；旧目录不会删除。Windows 安装器沿用原 AppId，可从 0.4.x/0.5.x 原地升级。Android 的 `applicationId` 改为 `com.scterm.android`，系统会视为新应用，不能直接覆盖 `com.lshell.android`；请先在旧版导出连接，再安装新版并导入。旧 `lshell-connections` 导出文件仍可导入。

## 下载安装

Windows 安装程序（`.exe`）与 Android 安装包（`.apk`）均可在 GitHub Releases 下载：

<https://github.com/liamliu1986/scterm/releases/latest>

### 指南与视频教程

- **完整使用指南（含模型配置、故障排查、FAQ）**：[docs/GUIDE.md](docs/GUIDE.md)
- **AI 多连接运维工作台开发计划**：[docs/AI-MULTI-HOST-PLAN.md](docs/AI-MULTI-HOST-PLAN.md)
- **新功能演示视频**（约 49 秒）：Releases 中的 `Lshell-v0.1.6-tutorial.mp4`
- **完整上手指南视频**（约 3 分 18 秒，含模型配置）：Releases 中的 `Lshell-v0.1.6-full-guide.mp4`

## 功能特性

<img src="docs/images/ai-multi-host.png" alt="AI 多主机会话：命令目标、执行结果、拒绝状态与复制操作" width="420">

- **SSH 连接管理（目录树）**：新增 / 编辑 / 删除连接，支持密码认证与私钥认证（可带私钥口令）；端口留空时默认使用 `22`。
- **连接导出 / 导入（固定格式）**：左侧栏提供独立的「导出」与「导入」按钮。导出把全部连接与目录写成固定格式的 `scterm-connections` v1 JSON 文件（文件名形如 `scterm-connections-20261224-180000.json`），可勾选「包含密码等敏感信息」并设置导出密码，密码与私钥口令会用 AES-256-GCM（PBKDF2-HMAC-SHA256 派生密钥）加密写入，文件中不出现明文；导入接受新格式以及旧版 `lshell-connections` v1 文件，目录层级与中文目录名完整保留，重复连接自动跳过，未携带密码的连接导入后会提示补全密码。桌面端与 Android 端均支持。
- **连接目录树**：支持多级目录管理（路径用 `/` 分隔，如 `生产环境/电商/Web`），目录默认折叠，可手动展开 / 折叠，搜索时自动展开匹配路径；支持新建子目录、重命名、删除，删除目录时其中的连接自动移动到上级目录而不会丢失连接；新建或编辑连接时可选择已有目录或直接输入多级路径，保存后自动展开所在目录。桌面端侧边栏与 Android 连接面板均以树形缩进展示。
- **多标签交互式终端**：基于 JediTerm 的终端模拟器，直接通过 JSch 连接远程 shell，支持多标签页、断线重连与会话状态显示；在终端中按住 `Ctrl` 滚动鼠标滚轮可放大 / 缩小字体，终端行列数会自动重新适配当前窗口大小并通知远程 Shell（Android 外接鼠标同样支持）。
- **资源看板**：桌面端连接建立后，资源看板与文件管理位于 Console 下方的可最小化、可调高 Dock 中，可边看终端输出边查看指标；看板每 2 秒自动采集并刷新当前会话所在机器的 CPU 使用率与 1/5/15 分钟负载、内存与 Swap、网络实时上下行速率与累计流量、根目录与全部磁盘挂载点使用率。Android 端继续使用独立看板区域；采集命令只读且不会干扰交互式终端。
- **文件管理（SFTP）**：连接后可浏览远程目录（支持地址栏输入路径、上级目录、刷新），双击文件夹进入、文件可在线预览文本（最大 256 KB）与图片（最大 5 MB）；支持上传本地文件（可多选、覆盖同名文件、显示进度）与下载远程文件到本地；Android 端通过系统文件选择器 / 保存对话框完成上传下载。桌面端与 Android 端均支持。
- **内置 Nerd Font**：桌面端与 Android 端均内置 **JetBrainsMono Nerd Font Mono**（Regular / Bold），无需在系统额外安装字体即可完整显示 zsh / oh-my-zsh / Powerlevel10k 等主题中的 Powerline 分隔符与 Nerd Font 图标。
- **自动检查更新**：启动后自动请求 GitHub Releases 最新版本并在后台比对；发现新版本时弹窗展示更新内容与安装包大小，点击“立即更新”后下载并校验 SHA-256（直连 GitHub 下载过慢或失败时自动切换备用下载线路；Windows 随后自动启动安装向导并退出旧版本；Android 调用系统安装程序并引导授权“安装未知应用”）。桌面端侧边栏刷新图标与 Android 设置页均提供“检查更新”入口；离线或检查失败时启动检查静默跳过。
- **主机密钥校验**：每个工作区独立维护 `known_hosts`。支持“首次信任”（自动保存新主机密钥）和“严格校验”两种策略；主机密钥发生变化时始终拒绝连接。
- **AI 助手（OpenAI 兼容接口 / Anthropic Messages API）**：
  - 支持配置多个模型供应商，API Key 使用 **AES-256-GCM** 加密后保存在本机。
  - 支持“测试连接”“获取模型”并自动合并模型列表，可分别为对话模型与命令补全模型配置路由；补全模型留空时跟随对话模型。
  - 支持 `@连接名` 或目标按钮明确选择已连接会话；搜索覆盖名称、主机、用户名与目录，支持键盘和鼠标。消息、回复、审批卡片、失败重试及执行后续聊均保留原目标，切换标签不会串连接。
  - 全局时间线按连接隔离模型上下文：每次请求只携带目标会话的终端摘录、最近命令及对应主机的历史消息。
  - 回复、消息、命令、解释和执行结果均可选择或一键复制；代码块可单独复制。支持复制整段对话及导出 Markdown，导出按会话与工具调用 ID 和发生顺序关联目标、命令及实际接收结果；远端截断会明确标记。
  - 支持全局补充提示词（最多 8000 字）和连接级 AI 规则（最多 4000 字），内置生产 / 测试环境模板；规则随连接导出。清空即可恢复默认，自定义提示词不能绕过风险检查与人工审批。
  - AI 只能提出待执行命令（`run_command`），**必须由用户点击“执行”批准后才会运行**，也可以点击“拒绝”把拒绝结果反馈给 AI；“取消”只终止本地等待审批/等待响应，不向 AI 反馈拒绝结果。
  - 批准后的命令通过目标 SSH 会话的独立非交互执行通道运行，自动捕获命令输出与退出码回传给 AI 继续分析；`cd`、`export` 不跨命令保留。
  - 桌面端提供命令审计日志：自动记录目标、完整命令、风险原因、审批方式、执行状态、退出码、耗时和输出长度，可按连接、时间、风险、状态和关键词筛选并导出 Markdown 或 JSON；远程输出正文不会额外写入审计文件。Android 审批流也会写入同一格式的本地 JSONL，移动端浏览页后续提供。
- **终端内 AI 补全**：取消底部独立命令输入框，直接在交互式终端中输入命令。停止输入 3 秒或按 `Ctrl+Tab` 时调用补全模型，在终端内生成最多 10 个有序候选预测，每个候选附带一句简短中文说明（解释该命令的大概意义或效果），方便快速选择；可用鼠标点击或 `↑` / `↓` + `Enter`（或数字键 `1`–`0`）选择，选中后只会把补全内容填入当前终端输入行，不会自动执行，仍需你确认后按 `Enter`。适用于桌面端与 Android 端（Android 可点击候选项填入）。
- **界面语言**：全部界面与提示均为中文。

## 环境要求

- JDK 21（项目自带 Maven Wrapper `mvnw` / `mvnw.cmd`，无需安装 Maven）
- 可用的 SSH 服务器
- 可选：OpenAI 兼容接口（如 Ollama、DeepSeek、OpenAI 等）或 Anthropic API，用于 AI 对话与补全

## 构建与运行

Windows（PowerShell / CMD）：

```powershell
# 运行全部单元测试并打包可执行 jar
.\mvnw.cmd package

# 仅运行测试
.\mvnw.cmd test

# 启动桌面客户端（默认使用当前用户主目录下的 ~/.scterm 作为数据目录）
java -jar target\scterm.jar
```

macOS / Linux：

```bash
./mvnw package
java -jar target/scterm.jar
```

打包产物为 `target/scterm.jar`（可执行 shade jar，包含全部依赖）。

### Windows 安装程序（.exe）

项目提供基于 **jpackage + Inno Setup 6** 的安装包构建脚本：

```powershell
# 需要 JDK 21（含 jpackage）和 Inno Setup 6（ISCC.exe 在 PATH 中，或设置 ISCC 环境变量）
.\installer\build-installer.ps1
```

脚本会先构建 `target/scterm.jar`，用 `jpackage` 生成自带精简 Java 运行时的应用镜像（内部目录为 `build/app-image/Scterm`），再用 Inno Setup 编译为单文件安装程序：

```
dist\Scterm-Setup-0.6.0.exe
dist\Lshell-Setup-0.6.0.exe   # 同内容旧文件名别名，供 0.4.x/0.5.x 更新器识别
```

安装包特性：中文安装向导、按用户安装（无需管理员权限）、开始菜单与可选桌面快捷方式、自带卸载程序、自动关联应用图标；无需目标机器预装 Java。全新安装默认使用 `Programs\Scterm` 目录；从旧版同 AppId 原地升级时，Inno 会沿用注册表记录的旧安装目录（通常是 `Programs\Lshell`），安装器会先清理旧 `app/`、`runtime/`、旧 exe 与旧快捷方式，再放入 `Scterm.exe`。卸载不会删除 `~/.scterm` 中的个人数据。

### 配置项

通过 JVM 系统属性或环境变量配置：

| 系统属性 | 环境变量 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `scterm.dataDir`（兼容 `lshell.dataDir`） | `SCTERM_DATA_DIR`（兼容 `LSHELL_DATA_DIR`） | `${user.home}/.scterm` | 本地数据目录 |
| `scterm.connectTimeoutMs`（兼容旧键） | `SCTERM_CONNECT_TIMEOUT_MS`（兼容 `LSHELL_CONNECT_TIMEOUT_MS`） | `12000` | SSH 连接超时（毫秒） |
| `scterm.execDefaultTimeoutSeconds`（兼容旧键） | `SCTERM_EXEC_TIMEOUT_SECONDS`（兼容 `LSHELL_EXEC_TIMEOUT_SECONDS`） | `60` | AI 批准的命令执行超时（秒），超时会向终端发送 Ctrl+C 中断 |
| `scterm.updateMirror` | — | `https://gh-proxy.com/,https://ghproxy.net/` | 更新包备用下载镜像前缀（逗号分隔），直连 GitHub 过慢时按顺序尝试；下载后仍会校验 GitHub Release 提供的 SHA-256 |
| `scterm.updateApiUrl`（兼容 `lshell.updateApiUrl`） | — | GitHub Releases API | 仅用于测试/自建镜像的更新检查接口地址 |

示例：

```powershell
$env:SCTERM_DATA_DIR = "D:\scterm-data"
java -Dfile.encoding=UTF-8 -jar target\scterm.jar
```

### Android APK

`android/` 目录是 Android 版本（原生 WebView 外壳 + 共享桌面端核心服务 + xterm.js 终端），功能与桌面端同步：

- SSH 连接管理、known_hosts 校验、密码 / 私钥认证（API Key 与密码同样使用 AES-256-GCM 加密保存在应用私有目录）；
- 交互式终端（xterm.js）；
- AI 助手：OpenAI 兼容接口 / Anthropic API、多供应商与路由设置、“测试连接 / 获取模型”、`@连接名`/目标按钮选择已连接会话、跨重连保留目标提示、命令卡片“拒绝 / 取消 / 执行”审批；等待 AI 响应或等待批准时，输入框右侧按钮可作为停止入口取消本地等待；支持长按选择、复制代码 / 命令 / 实际接收结果、导出 Markdown，以及全局和连接级补充提示词；点击执行后自动收起 AI 面板，命令通过原会话的独立执行通道运行；
- 终端内 AI 补全：直接在终端输入命令，停顿 3 秒或连接外接键盘按 `Ctrl+Tab` 生成最多 10 个候选预测，每个候选同时展示补全后的命令和简短中文说明；点击候选项（或方向键 + `Enter` / 数字键）只会填入当前输入行，不会自动执行。
- 终端内置 JetBrainsMono Nerd Font Mono 字体（随 APK 打包在 `assets/www/fonts`），zsh 提示符中的 Powerline 分段与 Nerd 图标可完整显示。
- 终端字体缩放：桌面端与 Android 端（外接鼠标）均支持在终端中按住 `Ctrl` 滚动鼠标滚轮放大 / 缩小字体，缩放后自动重新计算行列数适配窗口。

```powershell
# 需要 JDK 17+ 与 Android SDK（platforms;android-35、build-tools;35.0.0）
# 可通过 ANDROID_HOME 或 android\local.properties 指定 SDK
.\android\build-apk.ps1
```

脚本会优先复用 `~/.lshell-android` 中的原有 release 密钥（若存在），否则在 `~/.scterm-android` 创建新密钥；发布新版必须继续使用同一签名密钥：

```
dist\Scterm-Android-0.6.0.apk
```

最低支持 Android 8.0（API 26）。使用 `-Debug` 可构建调试包。首次使用请在“设置”中配置 AI 供应商（如本地 Ollama 填 `http://<主机>:11434/v1`，API Key 可留空，点击“获取模型”），再到“路由设置”保存对话模型。应用已允许 HTTP 明文流量，便于连接局域网 Ollama 等服务。

## 安装与卸载

### Windows

1. 双击运行 `Scterm-Setup-x.y.z.exe`（旧版应用内更新可识别同内容的 `Lshell-Setup-x.y.z.exe`），按中文向导完成安装；全新安装默认使用当前用户的 `Programs\Scterm`，无需管理员权限。
2. 从 0.4.x/0.5.x 升级时沿用同一 Windows AppId；安装目录可能继续显示为旧的 `Programs\Lshell`，但程序入口会更新为 `Scterm.exe`，旧 `Lshell.exe`、旧 jar/runtime 和旧快捷方式会被清理。
3. 安装完成后可从开始菜单或桌面快捷方式启动 `Smartchat Term`。应用启动后会自动检查 GitHub Releases 更新；也可以在左侧栏顶部点击刷新图标手动检查。点击“立即更新”会下载并校验 SHA-256 后启动新版本安装向导，安装完成后重新启动即可。
4. 在“设置 → 应用”或安装目录运行 `unins000.exe` 可卸载程序；个人连接与密钥数据保留在 `~/.scterm`，如需彻底清理请手动删除该目录及迁移前的 `~/.lshell`。

### Android

1. 将 `Scterm-Android-x.y.z.apk` 传到 Android 手机（Android 8.0 及以上），允许“安装未知来源应用”后安装。
2. v0.6.0 的包名是 `com.scterm.android`，与旧版 `com.lshell.android` 不同，不能覆盖安装；如需保留连接，请先在旧版使用「导出」生成加密或未加密的 `lshell-connections` / `scterm-connections` 文件，再在新版中导入。
3. v0.6.0 新包启动后会自动检查未来的 `Scterm-*` 更新；也可在“设置”面板底部点击“检查更新”。点击“立即更新”会下载并校验 APK，随后调起系统安装程序；首次更新需在系统设置中允许 Smartchat Term“安装未知应用”，授权返回后会自动继续安装。
4. 不要依赖旧版 `com.lshell.android` 的应用内更新迁移到新包：系统会把新 `com.scterm.android` 当作另一个应用安装，且不能读取旧包私有数据。请按第 2 步使用导出/导入。
5. 连接 SSH 主机时请确认“用户名”为远程服务器账号（安卓版不会自动填充本地账号）。
6. 应用数据（连接、加密密钥、known_hosts、模型配置）仅保存在对应应用私有目录，卸载应用即一并清除。

## 数据与安全

数据目录默认是 `~/.scterm`（macOS/Linux 下权限受限），包含：

- `scterm.json`：连接、供应商与路由配置。连接密码 / 私钥口令 / 供应商 API Key 均以 `enc:v1:<Base64>` 形式加密存储，不保存明文。
- `master.key`：32 字节随机主密钥（AES-256-GCM），首次使用时自动生成。**请勿泄露或随意删除**；若主密钥丢失或更换，已保存的密码与 API Key 将无法解密，需要重新填写。
- `known_hosts`：本工作区信任的 SSH 主机密钥。

更新连接或供应商时密钥字段的语义：留空（`null`）表示保留原值，传入空字符串 `""` 表示清除，非空字符串表示替换。

## 开源许可

Smartchat Term 以 **MIT + NO CLAUDE License（MITNC-1.0）** 开源发布，完整许可文本见仓库根目录的 [`LICENSE`](LICENSE)。该协议在 MIT 基础上增加 MITNC-1.0 第 2 条对 Excluded Party 的限制：

```
MIT + NO CLAUDE License (MITNC-1.0)

Copyright (c) 2026 Smartchat Studio

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, ... （完整条款见 LICENSE）
```

- 欢迎符合许可条件的个人与组织 fork、修改与再分发；分发时请保留版权、许可声明、Flow-Down 条款和 Excluded Party 限制。
- 项目内置的第三方组件（JSch、FlatLaf、JediTerm、Jackson、commonmark、SLF4J 等）与 **JetBrainsMono Nerd Font** 字体遵循各自许可，详见 [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md)。
- 桌面端左下角与 Android 端「设置」中均可直接查看开源许可与第三方声明。
- 贡献代码即表示同意以相同的 MITNC-1.0 许可协议贡献。

## 使用说明

1. **连接服务器**：点击左侧“新建连接”，填写连接名称、主机地址、用户名与密码（端口留空默认 `22`），保存并连接后会在中间区域打开终端标签页。
2. **配置 AI 模型**：点击左下角/右上角的“配置”（或“配置 AI 模型”），在“模型供应商”中添加供应商，例如：
   - Ollama（OpenAI 兼容）：`Base URL` 填 `http://<host>:11434/v1`，API Key 留空，点击“获取模型”；
   - DeepSeek / OpenAI / Anthropic 等按对应协议填写 Base URL 与 API Key。
   - 然后在“路由设置”中选择对话模型与命令补全模型并保存。
3. **AI 助手对话与审批**：右侧 AI 面板在存在已连接的终端会话后可用，可用 `@连接名` 指定目标。发送需求后，AI 会给出带目标标识的命令卡片；点击“执行”后命令通过原会话的独立执行通道运行，结果回传 AI 继续总结；点击“拒绝”则不会执行该命令并把拒绝结果回传 AI；点击“取消”或等待态停止按钮只结束本地等待，不会自动触发 AI 继续总结。若命令已开始远程执行，当前版本不提供伪造的“远程终止”，需等待执行结束或超时。
4. **终端内 AI 补全**：直接在终端输入命令前缀（例如 `uname -`），停顿 3 秒或按 `Ctrl+Tab`，终端内会浮动显示最多 10 个 AI 预测候选，每个候选包含补全后的命令和一句简短中文说明（该命令的大概意义）；用鼠标点击候选，或按 `↑` / `↓` 选择后按 `Enter`（也可按数字键 `1`–`0`），候选内容只会填入当前终端输入行，不会自动执行；确认无误后按 `Enter` 运行。继续输入或按 `Esc` 可关闭候选列表。
5. **终端字体缩放**：在终端区域按住 `Ctrl` 并滚动鼠标滚轮，向上滚动放大字体、向下滚动缩小字体（支持 8–32 号）；缩放后终端会自动按新字体重算行列数并适配当前窗口。
6. **导出 / 导入连接**：点击左侧栏的「导出」按钮可把全部连接与目录保存为 `scterm-connections` v1 JSON 文件；点击「导入」按钮选择该格式的文件即可恢复连接（若文件包含加密的敏感信息，导入时会要求输入导出密码）。

## 测试

单元测试位于 `src/test/java`，覆盖：

- `SecretCipher`：AES-256-GCM 加解密、随机 IV、主密钥持久化与错误密钥失败；
- `ConnectionService` 与 `ConnectionTransferService`：连接校验、密码加密落盘、密钥更新语义与回滚，`scterm-connections` 导出 / 导入、旧 `lshell-connections` 文件兼容（含加密敏感信息、密码错误、格式非法、重复跳过）；
- `AppPropertiesCompatibilityTest` / `AppStoreMigrationTest`：旧 `LSHELL_*` / `lshell.*` 配置回退，以及旧 `~/.lshell` 工作区到 `~/.scterm` 的一次性复制迁移；
- `ProviderService`：供应商校验与 URL 规范化、模型合并、API Key 加密、自动路由、路由校验与清理、连接测试与错误翻译；
- `KnownHostsRepository`：首次信任持久化、严格模式、主机密钥变更拒绝与条目删除；
- `CompletionPostProcessor` 与 `ShellCommandCapture`：补全后处理、交互式 Shell 中隐藏包装文本、实时输出过滤、退出码与输出解析、超时与截断；
- `OpenAiCompatibleClient`、`AnthropicClient`、`AiService`：请求/响应解析、工具调用历史、错误响应、模型列表、补全路由回退等（使用本地 `HttpServer` 模拟服务）。

```powershell
.\mvnw.cmd test
```
