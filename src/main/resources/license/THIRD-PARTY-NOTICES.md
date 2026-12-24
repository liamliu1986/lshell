# 第三方组件与许可声明

Smartchat Term（SCterm，原项目名 Lshell）自身代码以 **MIT + NO CLAUDE License（MITNC-1.0）** 发布（见仓库根目录的 [LICENSE](LICENSE)）；兼容技术标识不代表项目品牌仍为 Lshell。
本项目在桌面端（Windows 安装包 / 可执行 jar）与 Android 端（APK）中**打包或使用了**下列第三方组件，
它们各自遵循其原始许可协议；本项目未修改这些第三方组件的源代码。

## 桌面端（Java / Swing）

| 组件 | 用途 | 许可 |
| --- | --- | --- |
| [com.github.mwiede:jsch](https://github.com/mwiede/jsch) | SSH / SFTP 客户端 | BSD-3-Clause |
| jzlib（随 JSch 打包） | zlib 压缩支持 | BSD-style (JZlib License) |
| jBCrypt（随 JSch 打包） | 口令哈希支持 | ISC License |
| [com.formdev:flatlaf](https://github.com/JFormDesigner/FlatLaf) | Swing 外观与主题 | Apache-2.0 |
| [org.jetbrains.jediterm:jediterm-core / jediterm-ui](https://github.com/JetBrains/jediterm) | 终端模拟器 | Apache-2.0 |
| org.jetbrains:annotations（随 JediTerm 打包） | 注解 | Apache-2.0 |
| [com.fasterxml.jackson.core:jackson-databind](https://github.com/FasterXML/jackson) | JSON 序列化（本地配置存储） | Apache-2.0 |
| [org.commonmark](https://github.com/commonmark/commonmark-java) | Markdown 渲染 | BSD-2-Clause |
| [org.slf4j:slf4j-simple](https://github.com/qos-ch/slf4j) | 日志门面 | MIT |
| [org.junit.jupiter:junit-jupiter](https://github.com/junit-team/junit5) | 单元测试（仅构建期使用） | EPL-2.0 |

## 字体

| 资源 | 说明 | 许可 |
| --- | --- | --- |
| **JetBrainsMono Nerd Font Mono**（Regular / Bold） | 随应用打包，用于终端渲染 Nerd Font 图标 | SIL Open Font License 1.1（完整条款见 `src/main/resources/fonts/OFL.txt` 与 `android/app/src/main/assets/www/fonts/OFL.txt`） |

## Android 端

- Android 端复用与桌面端相同的核心 Java 源码（连接管理、加密存储、AI 客户端、监控采集等），
  许可声明同上。
- 前端界面基于 **xterm.js**（MIT License，https://github.com/xtermjs/xterm.js），
  在 `android/app/src/main/assets/www/vendor/` 中以预构建文件形式分发。

## 说明

- 上述第三方组件的完整许可文本会随各自构件一并分发（桌面端构建产物中的 `META-INF/LICENSE*`）。
- 如果某个第三方组件的许可条款与本项目 MITNC-1.0 声明中的附加限制产生冲突，第三方组件自身代码仍以其原始许可为准；MITNC-1.0 的附加限制仅适用于本项目自身代码与相应衍生分发。
- Smartchat Term 不包含任何按商业许可或订阅制提供的专有 SDK。
