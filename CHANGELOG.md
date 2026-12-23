# Changelog

本项目的重要变更都会记录在这里，格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [1.2.7-2024.3] - 2026-12-23

### Changed

- 左侧栏 `Requests` / `Scenarios` / `MCP` 三个分区改为共享整个侧边栏的高度：收起 `Scenarios` 和 `MCP` 后，
  展开的 `Requests` 会自动占满剩余空间，请求树因此能显示更多条目，不用再对着大片空白。只展开另外任一分区时，
  它也同样占满侧边栏。
- 多个分区同时展开时，多余高度由展开的分区共享；窗口高度不足时保留滚动，不会挤压各分区的内容。

## [1.2.6-2024.3] - 2026-12-04

### Added

- MCP 工具测试的 `Response` 支持 JSON 折叠，和请求响应一致：新增 `Fold` / `Unfold` 按钮，同时打开折叠边栏，
  可以直接点行号栏的箭头折叠任意层级。`Pretty JSON` 关闭时不会折叠，因为原始文本没有可靠的结构。
- MCP 工具测试的 `Response` 新增 `Wrap lines` 开关。

### Changed

- 折叠逻辑抽成共享的 `JsonEditorFolding`，HTTP 响应面板和 MCP 工具面板使用同一份实现，避免两处行为逐渐分叉。
  HTTP 响应面板的行为没有变化（折叠、`Fold` / `Unfold` 文案、行号均保持原样）。

## [1.2.5-2024.3] - 2026-12-04

### Added

- MCP 工具测试的 `Request Parameters` 新增 `Format` 按钮，用与 HTTP Body 相同的格式化逻辑重新缩进参数 JSON。
  格式化器是展示用途而非校验器：无法识别的输入保持原样，不会破坏刚写到一半的内容。
- MCP 工具测试的 `Response` 新增 `Pretty JSON` 开关（默认开启）和 `Copy` 按钮。关掉开关可以看到服务器返回的原始
  紧凑文本，`Copy` 复制当前编辑器里看到的内容。

## [1.2.4-2024.3] - 2026-12-04

### Added

- MCP 工具测试：新增 `MCP` 分区和工具测试面板，可以连接 MCP 服务器、浏览 `tools/list` 返回的工具并直接调用
  `tools/call`，响应区按 JSON 高亮展示结果。传输方式支持 `Streamable HTTP`（默认，每次请求直接 POST）和
  `HTTP + SSE`（旧版，先 GET 读取 `endpoint` 帧再 POST）；`STDIO` 已在模型中预留，暂未实现。
- MCP 连接支持自定义 Header，`Authorization: Bearer eyJhbGciOi...` 这类鉴权信息随每次 JSON-RPC 请求发送。
- MCP 工具参数和连接 Header 都支持 `{{变量}}` 与 `{{函数()}}` 模板，变量取自当前激活环境，例如
  `{"auth": "{{concat('Bearer ', token)}}"}`。模板在发出前完成解析：变量未定义或解析后不是合法 JSON 会直接报错，
  不会把字面量 `{{...}}` 发给服务器。值需要保留数字或布尔类型时不加引号（`{"limit": {{pageSize}}}`）。
- MCP 分区内可添加、编辑、删除连接，连接右键提供 `Refresh` 和 `Edit…`。
- MCP 工具列表按「工具名 + 说明」两行渲染：名称加粗，说明灰色小字并折叠为单行，完整描述保留在悬停提示中。

### Changed

- 左侧栏由「请求树 + 场景列表」上下分割改为 `Requests` / `Scenarios` / `MCP` 三个可折叠分区，每区独立展开收起，
  展开一个不会收起其他分区。
- 点击分区标题**只做折叠展开**，不再切换右侧内容；只有点击分区内的请求、场景或 MCP 连接才会切换右侧面板。
  这样去掉了点击标题就跳走、需要再点回来的来回操作。
- 移除工具栏的 `Spring` 和 `MCP` 按钮。Spring 扫描改为分组右键菜单的 `Import Spring Endpoints`，
  MCP 操作集中在左侧栏。
- 去掉请求树和场景列表内部重复的 `Requests` / `Scenarios` 标题，标题只保留在分区头上。
- MCP 工具测试面板去掉了重复的连接下拉框和 `Edit…` 按钮（左侧栏已能选择和管理连接），右侧也去掉了与左侧
  重复的工具名和描述，改为 `Request Parameters` 标题并在其后显示当前工具名。

### Fixed

- 点击左侧 `MCP` 分区里已经选中的连接没有反应。原因是列表在构建时就把第一条设为选中，再次点击选择没有变化，
  `ListSelectionListener` 不会触发；现在左键点击总会切换右侧面板。
- 刷新或编辑连接导致列表重建时，右侧面板会被强行切走；现在列表重建不再改动右侧内容。
- MCP 工具测试面板左侧 `Tools` 标题被过滤输入框覆盖而始终不可见。
- 打开工具窗口时因分区尚未创建就回调 `setActive` 而抛 `NullPointerException`，导致整个面板空白。

## [1.2.3-2024.3] - 2026-11-24

### Added

- 请求支持导入 / 导出：请求树顶部新增 `Import` / `Export` 按钮，分组和请求右键菜单可单独导出这一组或这一个请求，
  导出格式为自包含 JSON（分组、方法、URL、参数、Header、Body、出参规则、全局开关全部保留），可在其他项目导入。
- 请求树新增搜索框，按名称、方法或 URL 实时过滤，过滤时自动展开匹配分组。
- 请求右键新增 `Add to Scenario`，未打开场景时可选择目标场景。
- `Add Step` 请求选择器按分组归类展示。
- 场景画布：节点 hover 出现 `+` 按钮（右侧连线、下方加步骤），连线中点支持拖拽调整弧度。
- 响应区新增 `Raw` 视图，查看未格式化的原始响应文本。
- 请求历史支持按 URL、方法、名称、环境筛选。
- 环境设置支持导出 / 导入环境变量。

### Fixed

- 快速连续触发导入时，同一份请求文件会被重复写入，导致请求成倍增加；现在同一文件在短时间内重复导入会被拦截并提示。
- 响应面板多次折叠 / 切换响应时抛出 `Fold regions must be added or removed inside batchFoldProcessing() only`；
  现在清理折叠区域前会先校验区域是否仍然有效。
- 连线控制点首次拖拽时会突然跳到很远的偏移，现在按按下位置计算增量。

## [1.2.2-2024.3] - 2026-11-10

### Changed

- 分支版本号更新为 `1.2.2-2024.3`，仍低于 `main` 的 `1.2.2`，避免在同时兼容的新 IDE 上覆盖主版本。

### Fixed

- 从 Controller 的 Gutter 图标生成请求时，没有显式写 `defaultValue` 的 `@RequestParam` 会把 Spring 的
  `ValueConstants.DEFAULT_NONE` 哨兵（`\n\t\t\n\t\t\n\uE000\uE001\uE002\n\t\t\t\t\n`）当作默认值写进
  Params。这三个私用区字符在部分字体里显示成放大镜/对号/方块，前后还带着大量空白，发送时会作为真实参数值
  影响查询。现在生成请求时会识别并忽略这个哨兵；打开旧项目时也会自动清理已经保存到 Params 和 URL 里的值。

## [1.2.1-2024.3] - 2026-11-10

### Changed

- 分支版本号更新为 `1.2.1-2024.3`，仍低于 `main` 的 `1.2.1`，避免在同时兼容的新 IDE 上覆盖主版本。

### Added

- 请求树支持拖拽排序：拖动分组调整分组顺序，拖动请求调整请求顺序（按落点在目标行的上半/下半部分插入到前面/后面），
  把请求拖到分组行上会移动到该分组末尾；请求树 → 场景画布的拖拽保持不变。
- Spring 导入的请求右键新增 `Go to Source`，通过请求上保存的 `springKey` 找到 Controller 方法并打开对应代码位置；
  方法已被删除或请求是手工创建时不会显示。

### Fixed

- 在 `Params` 表格里编辑参数值后，`Path Params` 里的路径参数会消失或值被清空：表格改动会实时重写 URL，
  `JTextField.setText()` 先删除旧文本再插入新文本，删除事件让 URL 监听器看到空串并把 Path 参数清空了。
  现在 URL 监听器在内部同步期间完全跳过，只在最终 URL 上同步一次；Path 参数表也会记住占位符最后一次的值，
  暂时从 URL 消失再恢复时不会丢值，并加了回归测试。

## [1.2.0-2024.3] - 2026-11-06

### Changed

- 新增 `release-2024.3` 兼容分支：`intellijIdea("2024.3.6")`、`since-build=243`、JVM target 21、
  Kotlin stdlib API 2.0；`main` 分支继续面向 IntelliJ IDEA 2026.2+ / JVM 25。
  分支版本号为 `1.2.0-2024.3`，低于 `main` 的 `1.2.0`，避免在同时兼容的新 IDE 上覆盖主版本。

### Added

- 全局 Header / 全局 Params 支持**按请求关闭**：`Params` / `Headers` 页签右上角新增 `Use global params` /
  `Use global headers`，默认勾选。登录等尚未生成 `{{token}}` 的请求可以取消勾选，发送时不会合并、也不会解析
  对应的全局项，避免 `Authorization: Bearer {{token}}` 在登录前报未解析变量；其他请求继续默认使用。
  选择保存在请求上，复制请求、cURL、场景运行和场景 JSON 导出都会遵守。
- 模板函数：在 `{{...}}` 中调用函数，对变量做编码、哈希、签名等处理，例如
  `{{base64(token)}}`、`{{urlencode(base64(token))}}`、`{{rsaEncrypt(secret, rsaPublicKey)}}`。
  - URL、Query、Path、Header、Body 和环境变量值都支持；场景运行作用域里的上游出参同样可用。
  - 内置 `base64`/`base64url`/`base64ToHex`/`hexToBase64`/`urlencode`/`urldecode`/`hex`/`unhex`、
    `md5`/`sha1`/`sha256`/`sha512`、`hmacSha256`/`hmacSha256Base64`、`concat`/`lower`/`upper`/`reverse`/
    `trim`/`length`/`replace`/`default`/`substring`/`jsonEscape`。
  - 内置 RSA：`rsaEncrypt`（OAEP-SHA256）、`rsaEncryptPkcs1`、`rsaDecrypt`、`rsaDecryptPkcs1`、
    `rsaSign`（SHA256withRSA）、`rsaVerify`；支持 PKCS#8/X.509 和旧式 PKCS#1 PEM 密钥。
  - 旧版 `OhDave` RSA：`ohDaveRsa(value, exponent, modulus)`，按 f2eweb/`user_ag` 登录的分块
    raw RSA + hex 格式实现；密码反转后用 `ohDaveRsa(reverse(password), exponent, modulus)`，
    不要使用标准 `rsaEncrypt`/`rsaEncryptPkcs1`，也不要用 `encoded` 代替 `exponent`/`modulus`。
  - 纯宏：工具栏 `Functions` 里定义名称、参数和表达式，例如
    `bearer(value) = concat('Bearer ', base64(value))`，请求里用 `{{bearer(token)}}`；
    宏只能使用参数、字面量和其他函数，不能读环境变量；保存时校验语法、未知函数、参数个数和重名，
    递归调用最多 20 层。
  - `Functions` 对话框新增 `Built-in` 页：完整列出内置函数的类别、签名、示例和使用范围，支持过滤、
    查看说明和一键复制示例；`My functions` 页继续管理项目宏。
  - 场景校验从函数参数中提取真实变量依赖（`{{base64(token)}}` 依赖 `token`），并在运行前报告
    未知函数、参数个数错误和模板语法错误。
  - 函数目录和使用说明见 [`docs/template-functions.md`](docs/template-functions.md)。
- Headers 的 Key 单元格增加下拉选择：内置 31 个常用 HTTP Header（`Authorization`、`Content-Type`、
  `If-None-Match` 等），点 `▾` 选择，也仍然可以直接手写任意 Header 名；环境级的 `Global Headers`
  表格同样支持。
- `Environments` 对话框打开时自动定位到当前活动的环境，不再总是显示第一个。
- 响应提取（Extract）：请求编辑器新增 `Extract` Tab，用声明式路径把响应里的值写入当前环境变量，
  并在响应区新增只读 `Variables` Tab 展示结果。
  - 路径语法：`data.a.b`、`data.items[0].id`、`data.items[-1].id`、`data["a.b"]`、
    `headers.X-Request-Id`、`status`、`statusText`。
  - 每次响应自动执行，也可用 `Run now` 对上一次响应重跑；变量留空时自动取路径末段命名。
  - `Variable` 单元格编辑时直接列出当前环境已有变量，点选即可复用；支持 `Ctrl+Space` / `Alt+↓` / `▾`
    重新打开列表，输入 `{{name}}` 会自动去掉花括号。
  - 同名变量更新（含重新启用），否则追加；`baseUrl` 保留；失败时不覆盖旧值。
  - 失败原因（路径不存在、`null`、非 JSON、截断、二进制）逐行显示。
- 场景编排（Scenarios）：把多个请求串成一条活动网络图，一次运行整条链路。
  - 在请求树下方新增 `Scenarios` 列表：新建、重命名、复制、删除、过滤；选中场景后在同一工具窗右侧打开编辑面板，
    和请求的操作方式一致，不再有单独的 `Scenarios` 工具窗或编辑器 Tab。
  - 场景编辑器：步骤表按依赖顺序显示请求、`Runs after`、运行状态、HTTP 状态、耗时和抓取值；`+ Add step`
    从可搜索的请求选择器添加步骤；检查器可改请求、依赖（自动维护 Start/End 连线并拒绝环）、
    `Expect status`（`2xx` / `404` / `200-299` / 列表）、单节点超时和 JSONPath 出参，并可从请求的 Extract
    规则一键同步；`Parameters` Tab 维护场景级默认参数。
  - 校验条：环、不可达/到不了 End、请求已删除、变量数据流、并行写同名变量；点击问题可跳到对应步骤。
  - 运行：有参数或缺失变量时弹出运行对话框（环境、参数、缺失变量）；运行面板实时显示每个步骤的状态、
    状态码、耗时、失败原因和抓取值，结束后列出最终运行变量；失败即停，未开始的步骤标记为 skipped。
  - 运行期变量优先级为“环境 + baseUrl < 运行参数 < 上游出参”，只存在于本次运行，不写回环境；
    每次运行使用一个共享 `HttpClient`，避免逐节点重复 TLS 握手。
  - 数据流校验在发出请求前完成，删除被引用的请求会直接阻止运行并给出明确提示。
  - 图形视图：顶部 `Steps | Graph` 切换；画布支持拖动节点、从右侧端口拖到另一个节点左侧端口建立依赖、
    非法连线（自环、重复、成环、连到 Start/End）在拖动时标红并提示；Delete 删除步骤/依赖，Start/End 受保护；
    Ctrl+滚轮缩放、拖空白处平移、`Fit` 与 `Auto layout`（分层 + barycenter）。
  - 画布显示运行状态（pending/running/passed/failed/skipped）和 HTTP 状态码；点击画布节点与步骤表/检查器同步，
    点击运行面板结果行也会选中画布节点。
  - 撤销/重做：节点和边的深拷贝快照，最多 50 步，覆盖画布拖动、连线、删除、自动布局以及步骤增删；
    节点坐标保存在项目文件中，重启后保持。
  - 节点响应查看器：底部新增 `Response` Tab，显示当前选中步骤在本次运行中保留的响应，切换步骤同步更新；
    不会重新发送请求。
  - 可选出参：每条出参可取消 `Required`，可选规则失败不会让步骤失败，也不会把失败值传给下游。
  - 节点重试：`Retries` 0–5，发送失败、状态不符或必选出参失败时自动重试；耗尽后的错误会标明尝试次数。
  - 请求树 → 画布拖拽：把请求拖到画布上，在松开位置创建步骤，并进入撤销栈。
  - 场景 JSON 导出/导入：`Scenarios` 列表的 `Export…` 会导出场景和它引用的请求（自包含），
    `Import…` 在目标项目里创建新的请求、分组和场景，节点/请求 ID 全部重新映射，不覆盖已有数据。
- 开源协议：Apache License 2.0（`LICENSE`），并补充 `NOTICE`、`DISCLAIMER.md`、`SECURITY.md`、
  `CONTRIBUTING.md`、Issue/PR 模板。
- 插件 zip 内置 `LICENSE`、`NOTICE`、`DISCLAIMER.md`。

### Changed

- 场景不再单独占一个工具窗或编辑器 Tab：`Scenarios` 列表放在请求树下方，选中场景后在同一工具窗右侧编辑；
  切到请求时场景面板保留并隐藏，再次点击场景即可恢复，切到另一个场景会释放上一个面板及其运行。
- 插件 vendor 信息更新为 `liuzhaowei`，并补充仓库地址。
- 全局 Header 和全局 Params 从项目级迁移到**环境级**：在 `Environments` 对话框新增 `Global Headers` /
  `Global Params` 页签（`Variables` 之后），每个环境各自维护，切换环境即生效。
  - 旧版本 `.idea/smart-request.xml` 里的项目级全局会一次性迁移到当时活动的环境，不会丢失。
  - 请求超时和是否跟随重定向仍为项目级设置，入口由 `Globals` 改为 `Settings`。

### Fixed

- 场景 `Response` Tab 连续查看多个步骤的响应时，`ResponsePanel` 在折叠批量事务外移除上一个 JSON 的手动折叠区域，
  IDEA 2026.2 会记录 `Fold regions must be added or removed inside batchFoldProcessing() only.`。
  现在手动折叠的移除也放在 `runBatchFoldingOperation` 内，并加了回归测试（`assertNoErrorLogged`）。
- Params / Path Params 单元格里的变量补全能弹出但“选不中”：弹窗获得焦点时不再被立即关闭；选中后直接
  修改文档，并按当前位置的部分变量名计算插入区间，不再依赖编辑器选区。

## [1.0.1] - 2026-11-03

### Added

- GitHub Actions：推送 `v*` tag 自动构建并发布 Release，附件为 `smart-request-<version>.zip`。

### Fixed

- 响应体较长时无法滚动：`EditorTextField` 会隐藏内嵌编辑器的滚动条，Swing 在没有可见滚动条时
  直接忽略鼠标滚轮事件。现在按需显示滚动条，滚轮、拖动滚动条和 `Shift + 滚轮` 都能正常使用。

## [1.0.0] - 2026-11-03

### Added

- 首个版本：项目级请求树与分组，环境变量与 `{{变量}}` 高亮/补全，Path 参数，Query/Headers 表格，
  URL 与 Params 双向同步，全局 Header/Params，请求历史与响应缓存，复制为 cURL。
- Spring Controller 扫描与一键导入，类/方法 Gutter 图标，基于 DTO 生成 JSON 请求体。
- 响应展示：状态码/耗时/大小、响应 Headers、JSON 语法高亮、折叠、搜索、Pretty JSON、自动换行。
