# AI Commits Codex

在 IntelliJ IDEA 的提交窗口中勾选改动，生成简体中文 Git 提交信息。可以沿用本机 Codex CLI 的登录，也可以使用 OpenAI 兼容接口的 API Key。

这是基于 [Blarc/ai-commits-intellij-plugin v2.20.1](https://github.com/Blarc/ai-commits-intellij-plugin/tree/v2.20.1) 的非官方定制版，当前版本为 **2.20.1.2**。仓库保留上游 Kotlin 源码、资源、Gradle Wrapper 和 [MIT 许可](LICENSE)。

## 快速开始

先按下方说明构建插件。在 IDEA 的「设置 → 插件 → 齿轮 → 从磁盘安装插件」选择生成的安装包 ZIP，按提示重启。GitHub 的源码 ZIP 不能直接安装。

> 此版本沿用上游插件 ID。安装后会替换原版，后续 Marketplace 更新也可能覆盖本地定制版。

### 使用本机 Codex 登录

1. 确认本机 Codex 已登录。若终端能直接运行 `codex`，可以用 `codex login status` 查看登录方式。需要使用订阅时，选择通过 ChatGPT 登录。
2. 在「设置 → 工具 → AI 提交信息」添加 **Codex CLI**。Windows 上将程序路径留空，插件会按当前注册的桌面应用位置查找 `codex.exe`，再检查常用目录和 `PATH`。也可以手动指定独立安装的可执行文件。
3. 点击「获取模型」或直接选「跟随 Codex 默认模型」。插件先调用 `codex debug models`，必要时读取本地 `models_cache.json`。点击「验证」会向模型发送一条简短请求，消耗少量额度。
4. 打开提交窗口，勾选要提交的文件或行，点击 AI Commits 按钮。检查生成的文字，再手动提交。

如果已经配置了其他客户端且尚未添加 Codex，可在生成按钮的下拉菜单中选 **Codex CLI（自动）** 临时使用，无需修改已保存的默认客户端。

### 使用 API Key

在同一设置页添加 **OpenAI** 客户端，填写 API Key、基础地址（例如 `https://api.openai.com/v1`）和可选的组织 ID。点击「获取模型」，插件会使用当前输入的凭据访问基础地址下的 `GET /models`。选择支持 Chat Completions 的文本模型，也可手填模型 ID。

- 若提示 API 余额用完，请检查该 Key 对应的 API 账户。要使用本机 Codex 订阅，请切换到前面的 Codex CLI 客户端。
- 若旧项目仍生成英文，请把项目或全局的「语言区域」切换为简体中文。新配置默认使用简体中文。
- 若 Codex 提示不支持某个模型，请重新获取模型，或清空模型 ID 跟随 CLI 默认值。

## 从源码构建

### Gradle 全量构建

使用 JDK 21 和仓库自带的 Gradle Wrapper。首次构建需要联网下载依赖和 IntelliJ Platform SDK。项目沿用上游的 IntelliJ Platform 2025.3 编译配置。

```powershell
.\gradlew.bat test buildPlugin
```

macOS 或 Linux 可运行 `./gradlew test buildPlugin`。安装包输出到 `build/distributions/`。模型及错误处理的单元测试使用本地模拟接口，无需真实 API Key。

### Windows 上复现 IDEA 2026.2 补丁包

[构建脚本](tools/build-idea-262.ps1) 使用 IDEA 自带的 JBR 和 Kotlin 编译器重新编译此版改动的 Kotlin 文件，保留上游其余类与依赖。脚本先校验上游 ZIP 的 SHA-256，只写入仓库的 `build/local-262/` 子目录，不会修改本机已安装的插件。

准备 PowerShell 7.2 或更高版本、IDEA 2026.2（构建号 262.13037 至 262.*）和[上游 v2.20.1 原版 ZIP](https://github.com/Blarc/ai-commits-intellij-plugin/releases/download/v2.20.1/ai-commits-intellij-plugin-2.20.1.zip)。将下方路径替换为本机位置。

```powershell
.\tools\build-idea-262.ps1 `
    -IdeaHome 'D:\Apps\IntelliJ IDEA 2026.2' `
    -BasePluginZip 'D:\Downloads\ai-commits-intellij-plugin-2.20.1.zip'
```

最后一行会输出可供 IDEA 从磁盘安装的 ZIP 路径。此脚本仅覆盖 2.20.1.2 的改动范围。若修改了其他源码或资源，请使用 Gradle 全量构建。

## 隐私与许可

生成时会把所选改动的 diff 交给所选客户端。提示词模板还可能包含分支名、任务信息、用户提示或历史提交信息。使用前请检查选中内容与排除规则，确保有权发送这些数据。Codex CLI 模式通过标准输入传递提示词，使用临时工作目录和只读沙箱。OpenAI 客户端使用 IDE 的 Password Safe 保存 API Key。

原作者为 Jakob Maležič，许可全文见 [LICENSE](LICENSE)。更多上游功能和提示词说明见 [原版 README](README.upstream.md)。上游发布流程存放在 [docs/upstream-github](docs/upstream-github)，本仓库不会自动发布到 JetBrains Marketplace。
