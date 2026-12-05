# JSON Handle for Android Studio

在 Android Studio 中查看和编辑 JSON。插件在本机处理文本，工作区随工具窗口标签页或 IDE 会话关闭而清除。

## 安装

支持 Android Studio 2026.1.x 和 2026.2.x（IDE 构建号 261 和 262）。在 **Settings → Plugins → ⚙ → Install Plugin from Disk…** 选择 `build/distributions/json-handle-0.1.6.zip`，按 IDE 提示重启。

## 使用

- 打开右侧 **JSON Handle** 工具窗口，在 **JSON** 标签页粘贴或输入文本。树会随文本更新，节点按 JSON 值的类型着色。解析失败时，编辑区会用红色标出第一处错误，底部显示行号、列号和原因。
- 展开对象或数组，选中节点后点击 **Edit Value…**。输入的替换值遵循 JSON 语法，例如字符串需要双引号。对象键名可以直接在源码区域修改。
- 在 JSON 工具窗口按 **Ctrl+F**（macOS 也可用 **⌘F**）打开搜索框。搜索忽略大小写，匹配的字段名或标量值在原文中标成黄色，当前匹配标成红色。在搜索框按 **Enter** 跳到下一项，按 **Esc** 收起搜索框。
- 选中树上的对象字段，按 **Ctrl+C**（macOS 也可用 **⌘C**）即可将原始字段名复制到剪贴板。
- 打开或粘贴有效 JSON 后，编辑区自动按两个空格缩进，保留键的顺序、重复键和数字精度。手动编辑时，离开输入框后再排版。
- 点击 **Send cURL…**，粘贴一条 HTTP 或 HTTPS 的 cURL 命令，也可直接用浏览器开发者工具的 **Copy as cURL (bash)**。插件使用系统的 curl，支持请求方法、请求头、Cookie 和内联请求体。收到 HTTP 2xx 且响应体为有效 JSON 时，会按两个空格缩进后填入当前输入框并刷新树。排版后超出编辑器长度限制时会填入原始响应。请求可以取消，遇到错误或非 JSON 响应时会在对话框里显示状态。
- 在编辑器内右键点击 **Open in JSON Handle**，可将选中文本或当前 `.json` 文件复制到独立的工具窗口标签页。需要写回时，从工具窗口复制编辑结果。
- 在 **Encode / Decode** 标签页可转换 Unicode 转义、UTF-8 Base64 和 URL 组件。

每个 JSON 文档最多 524,288 个 UTF-16 代码单元，最多嵌套 128 层。

## 构建

使用 Gradle 9.6.1 和本机 Android Studio。使用 2026.1.x SDK 时可用 JDK 21，使用 2026.2.x SDK 时将 `JAVA_HOME` 指向 IDE 自带的 JDK 25。插件以 Java 21 为编译目标。macOS 默认从 `/Applications/Android Studio.app/Contents` 读取 IDE SDK，可通过 `ANDROID_STUDIO_HOME` 或 `-PstudioHome` 指定包含 `lib` 的 IDE 安装目录。

```sh
gradle --offline buildPlugin
```

安装包输出到 `build/distributions/json-handle-0.1.6.zip`。
