# Smartchat Term / SCterm v0.6.2 发布说明

发布日期：2026-12-25

## 本次重点

v0.6.2 是 v0.6.1 之后的功能与兼容性更新，重点补齐“脚本上传到指定远程目录”的完整闭环、上传与执行审计关联、Android 端对等流程，以及华为/H3C 交换机 CLI 的终端 AI 预测。

本版本继续保持本地优先：连接配置、密码、私钥口令、API Key 和审计记录均保存在本机；脚本上传不会自动执行，AI 命令仍必须经过风险卡片、人工批准和会话绑定。

## 终端工作目录与上传目标保护

- 桌面端与 Android 端被动解析终端 OSC 7 上报的当前工作目录，不向远程 Shell 注入 `pwd` 等探测命令。
- 网络设备不上报 OSC 7、或当前 Shell 目录无法确认时，上传目录保持为空并显示警告；不会把 SFTP 家目录或提示符猜测冒充终端当前目录。
- 非交互式 AI 命令继续从会话默认目录启动；`cd`、`export` 等状态不跨命令保留，相关限制已写入 AI 上下文提示。

## 脚本上传到指定目录

- 支持从本地选择脚本，或将 AI 代码块直接保存为远程脚本。
- 上传预览展示目标连接、绝对目录、文件名、UTF-8 大小、SHA-256、同名冲突策略和执行位设置。
- 支持手动输入远程目录、浏览远程目录和新建目录。
- 同名文件支持失败中止、覆盖、自动重命名和备份；覆盖与备份策略需要二次确认。
- 可通过 SFTP 属性设置执行位，不通过远程执行 `chmod` 命令修改权限。
- 桌面端与 Android 端均提供“只上传”和“上传并执行…”两个独立动作；选择上传后执行时，上传成功后还会展示完整远程命令并创建独立风险审批卡片，不会在上传完成后自动运行。
- Android 本地脚本通过系统 SAF 文件选择器和 content Uri 输入流读取，限制 2 MB；大文件仍走文件面板的通用二进制上传通道，不创建固定临时脚本文件。

## 审计关联

- 上传成功或失败会写入 `FILE_UPLOAD` 审计，记录目标、路径、大小、SHA-256、冲突策略、备份/重命名结果和必要错误信息。
- 每次脚本上传生成 `upload_*` 关联 ID；上传审计、后续执行的 `ToolCallDto.id` 和命令执行审计共用该 ID。
- 桌面审计窗口改名为“命令与上传审计日志”，新增全部/命令执行/脚本上传筛选、事件类型列和中文状态/审批展示。
- 用户在上传预览弹窗主动取消时不产生上传审计；只有进入原生上传并得到成功/失败结果后才记录。

## 交换机 CLI 的 AI 预测

- 终端输入提取新增识别：
  - 华为 VRP：`<Host>`、`<Host-View>`；
  - H3C Comware / VRP 风格：`[Host]`、`[Host-GigabitEthernet0/0/1]`、`[Host-ospf-1-area-...]`；
  - Cisco 风格：`Host>`、`Host#`。
- 补全请求新增 CLI 画像：`HUAWEI_VRP`、`H3C_COMWARE`、`CISCO_LIKE` 或 `GENERIC_SHELL`。
- 网络设备场景的补全提示要求模型优先输出 `display`、`system-view`、`interface`、`vlan`、`port` 等设备 CLI 片段，不生成 Linux 命令、shell 包装语法、命令替换或额外换行。
- 普通 Bash/Zsh/PowerShell/cmd 提示符和 `[root@host ~]#` 等 Linux 括号提示符保持原有解析行为。
- 物理 Serial Console 串口传输不在本版本范围内；本次兼容的是 SSH 登录后的交换机/路由器交互 Shell。

## Android 版本信息

- `versionName`：`0.6.2`
- `versionCode`：`28`
- `applicationId`：`com.scterm.android`
- 继续使用既有 release 签名证书，可从 v0.6.1 直接覆盖升级。

## 兼容性与安全边界

- 桌面端继续使用 `%USERPROFILE%\.scterm`，保留旧 `~/.lshell` 数据的只读复制迁移逻辑。
- Windows 安装器沿用原 AppId，可从 0.4.x / 0.5.x / 0.6.0 / 0.6.1 原地升级。
- Android 包名继续为 `com.scterm.android`；旧 `com.lshell.android` 仍需通过连接导出/导入迁移。
- 不删除、移动或覆盖 GitHub Release 历史资产；v0.6.1 及更早版本的 `Lshell-*` / `Scterm-*` 资产保持不变。
- 不向华为 VRP / H3C Comware 等交互 Shell 注入 Linux 包装语法；AI 命令继续经过风险分析、人工批准和会话绑定。

## 验证范围

- 桌面端 `mvn test`：**224 项通过**，0 failures、0 errors。
- Android `node --test android/test/*.test.cjs`：**27 项通过**；`node --check android/app/src/main/assets/www/app.js` 通过。
- Android `gradlew --no-daemon assembleDebug` 构建成功；release APK 由 `android/build-apk.ps1` 构建并签名，`versionCode=28`、`versionName=0.6.2`，签名证书 SHA-256 与 v0.6.0/v0.6.1 一致。
- Windows 安装包使用隔离 `SCTERM_DATA_DIR` 完成启动冒烟；Ubuntu `.deb` 已核对包名、版本、架构和依赖。
- README 工作台截图已使用临时虚构演示数据重新生成并目检，侧栏版本号为 `v0.6.2`，不含真实主机、账号、密码或远程输出。
- Windows 安装包、Android release APK、Ubuntu `.deb` 均在发布前重新构建；最终大小与 SHA-256 见下方校验信息。
- 自动化验证不连接真实交换机、服务器、账号、密码或密钥。真实 SFTP 冲突/备份/重命名/权限、Android SAF provider 兼容性、上传后执行审批链、真机 OSC 7 和交换机提示符样本仍需人工验收。

## 校验信息

```text
Scterm-Setup-0.6.2.exe          SHA-256: cc6a5409c696ff3ed05ed1189ec2f2377662358ed037b117d9f1c311a202ee74
                                大小: 29,130,962 字节
Scterm-Android-0.6.2.apk        SHA-256: fb1bef6b8f7bf603571c8ba3c3a7bdab471e8b2352c1ef7f814f4aa19cb17456
                                大小: 4,258,126 字节
Scterm-Ubuntu-0.6.2-amd64.deb   SHA-256: 461c0375b58855b09964616287f75586db09fe16eb89f72e33d9236e2497e8db
                                大小: 9,699,596 字节
```

发布后以 GitHub Release 页面回读的文件大小和 SHA-256 为准。
