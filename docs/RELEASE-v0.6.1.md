# Smartchat Term / SCterm v0.6.1 发布说明

发布日期：2026-12-25

## 本次重点

v0.6.1 是 v0.6.0 之后的补丁版本，重点完善 AI 多主机运维体验：已保存但尚未打开的连接可以通过 `@连接名` 选择，并在真正发送消息或批准命令时按需建立 SSH 会话；同时补齐审批超时、工具循环保护、桌面品牌显示和 Linux 安装包构建。

本版本不改变 v0.6.0 的数据目录、包名和兼容迁移策略。

## AI 多主机会话

- `@` 候选列表同时展示当前在线会话和已保存但未打开的连接。
- 选择未打开的保存连接后，不会立即连接；只有发送消息或批准命令时才建立 SSH 会话。
- 发送或连接失败时保留原目标，不会把命令改发到当前终端或其他连接。
- 桌面端按需连接复用终端工作区的幂等打开、重连、输出镜像和会话闸门，避免重复连接与会话泄漏。
- Android 端使用独立后台会话承载按需连接，避免 `@A` 连接时关闭用户正在查看的 B 会话；后台会话可关闭，也可提升为前台终端。
- 取消等待只取消本地等待；不会伪造远程进程已终止。若命令已经进入远程执行状态，仍可能继续运行。

## 审批与执行保护

- 命令审批卡片支持临时调整单次执行超时，范围为 1–300 秒；该调整只影响本次审批，不修改全局配置。
- 未单独设置时继续读取 `execDefaultTimeoutSeconds` / `SCTERM_EXEC_TIMEOUT_SECONDS`。
- 新增工具循环上限，默认 50 轮，可配置范围 10–100；一轮表示 AI 一次返回的 assistant 命令批次。
- AI 命令仍必须经过风险卡片、人工批准和会话绑定；L4 命令继续要求二次确认。
- 不向华为 VRP / H3C Comware 等交互 Shell 注入 `echo`、`printf`、`$?` 等 Linux 包装语法。
- 审计日志继续只记录输出长度、截断状态、退出码、超时标记和必要元数据，不记录远程 stdout/stderr 正文或设备敏感输出。

## 桌面端与打包

- 采用工作室提供的“知了 × 终端 `>_`”品牌图标，源文件和可复现导出脚本纳入 `design/zhiliao-icon/`；整体配色调整为产品现用的深色海军蓝、青蓝与靛蓝渐变。
- Windows 安装包、Linux 菜单图标、Android 启动器（含 Android 8+ Adaptive Icon）、桌面窗口、侧边栏和欢迎页统一使用新品牌图形。
- 侧边栏品牌短名调整为 `SCterm`，避免品牌名与右侧操作按钮重叠；Windows 开始菜单/桌面快捷方式、Linux 应用菜单、Android 启动器名称、窗口标题和欢迎页名称统一使用 `SCterm` 简称，正式产品名保留在安装包描述和法律信息中。
- README 更新 Windows 桌面工作台截图，截图使用虚构演示数据，不包含真实主机、账号、密码或命令输出。
- 后续版本只发布 `Scterm-Setup-0.6.1.exe`、`Scterm-Android-0.6.1.apk` 和 `Scterm-Ubuntu-0.6.1-amd64.deb`，不再生成或发布新的 `Lshell-*` 资产；v0.6.0 及更早 Release 的历史资产保持不变。
- 新增 Ubuntu / Debian `.deb` 本地构建脚本，包名为 `scterm`，安装命令为：

```bash
sudo apt install ./Scterm-Ubuntu-0.6.1-amd64.deb
```

## Android 版本信息

- `versionName`：`0.6.1`
- `versionCode`：`27`
- `applicationId`：`com.scterm.android`
- 继续使用 v0.6.0 的 release 签名证书。

## 兼容性

- 桌面端继续使用 `%USERPROFILE%\.scterm`，并保留从旧 `~/.lshell` 只读复制迁移的逻辑。
- Windows 安装器沿用原 AppId，可从 0.4.x / 0.5.x / 0.6.0 原地升级。
- Android 新包名仍为 `com.scterm.android`；从旧 `com.lshell.android` 迁移仍需使用连接导出/导入。
- 历史 Release 中的 `Lshell-Setup-*`、`Lshell-Android-*` 资产不会被删除、移动或覆盖。

## 验证范围

- 桌面端 `mvn test`：199 项通过；新增 README 当前版本资产与发布说明存在性校验。
- Android `node --test android/test/*.test.cjs`：7 组、15 项通过；`node --check android/app/src/main/assets/www/app.js` 通过。
- Windows 安装包、Android release APK、Ubuntu `.deb` 均构建成功。
- README 工作台截图已使用隔离演示数据重新生成，侧栏版本号为 `v0.6.1`。
- 真实设备上的未打开连接 AI 查询、取消等待、错误密码/未知主机提示和 Android 后台会话体验仍建议在发布后手工验收。

## 校验信息

```text
Scterm-Setup-0.6.1.exe          SHA-256: 37a195af69ebfb78f10c62416296793e9e8f7cebb61e66374111bca1240d4252
                                大小: 29,076,176 字节
Scterm-Android-0.6.1.apk        SHA-256: 51955dfb172c40b9cdb52d5e4ec90bc5e454ea3437e1ea3dd649db0b54941830
                                大小: 4,239,538 字节
Scterm-Ubuntu-0.6.1-amd64.deb   SHA-256: 7b528551a36f917a211183ceaac14080ec049cb8d74e700e6528ff96c11386cc
                                大小: 9,646,252 字节
```

发布后以 GitHub Release 页面回读的文件大小和 SHA-256 为准。
