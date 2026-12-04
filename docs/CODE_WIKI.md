# GenBrush Code Wiki

> 面向 v1.5 代码状态的结构化代码地图：模块职责、关键类型、数据流、构建与约定。
>
> **事实源**：`CLAUDE.md` 描述项目结构与开发约定，`README.md` 面向使用者，本文是详细版。三者冲突时以 `CLAUDE.md` 为准。
>
> **历史说明**：v1.1 及更早版本的 SD WebUI 后端、LoRA 逻辑、`data/remote/` 与「双后端分发」已在 v1.2 全部移除，本文中不再保留相关章节。需要了解演进背景请查看 git 历史（`b99a467`、`84c6328`）。

## 目录

1. [项目概览](#1-项目概览)
2. [分层架构](#2-分层架构)
3. [目录结构](#3-目录结构)
4. [模块职责](#4-模块职责)
5. [关键类型](#5-关键类型)
6. [两个提供商对照](#6-两个提供商对照)
7. [核心流程](#7-核心流程)
8. [构建、签名与 CI](#8-构建签名与-ci)
9. [约定与已知限制](#9-约定与已知限制)
10. [版本历史](#10-版本历史)

---

## 1. 项目概览

| 属性 | 值 |
|---|---|
| 应用 / 包名 | GenBrush / `com.example.genbrush` |
| Gradle 模块 | 单模块 `:app` |
| 当前版本 | 1.5（versionCode 6，2026-12-04 发布 GitHub Release `v1.5`） |
| 语言 / 字节码 | Kotlin 2.2.10 / Java 11 |
| UI | Jetpack Compose + Material 3（BOM 2026.02.01） |
| 架构 | MVVM + Repository + Provider 抽象，手写依赖装配 |
| 源码规模 | 约 1.55 万行 Kotlin（78 个 `.kt`，含测试） |
| SDK | min 24 / target 36 / compile 36 |
| 构建 | Gradle 9.4.1（Kotlin DSL）+ AGP 9.2.1 + KSP 2.3.6，JDK 17+ |

核心功能：文生图、图像编辑、多提供商切换、模型管理、持久化生成任务与重启恢复、相册（搜索/筛选/排序/收藏/批量操作）、全屏查看、ZIP 数据迁移、诊断日志导出、API Key 加密存储、中英双语、Material 3 动态取色。

## 2. 分层架构

```
┌───────────────────────────────────────────────────────────────┐
│ UI 层 (ui/)  Compose Screens + ViewModel(StateFlow)            │
│  TextToImage      ImageEdit      Gallery      Settings         │
│  └─ FullImageViewerScreen（详情路由，直接使用 repository）      │
├───────────────────────────────────────────────────────────────┤
│ GenBrushApp（Application）：OkHttp / Gson / Coil / 依赖装配     │
│ AppNavigation：NavHost + 极简底栏 + settings/models + 参数回传 │
├───────────────────────────────┬───────────────────────────────┤
│ GenerationCore / Repository   │ PreferencesManager            │
│ 编排(纯 Kotlin) + Android 适配│ 异步能力配置缓存              │
│ GenerationTaskManager         │ configVersion 联动信号        │
│ 应用级执行 + 重启恢复         │                               │
├───────────────────────────────┼───────────────────────────────┤
│ ProviderRegistry              │ 本地存储 (data/local/)        │
│  ├─ DashScopeProvider         │  ImageStore → Room(images)    │
│  │   └─ DashScopeApi          │  GenerationTaskStore          │
│  ├─ AgnesProvider             │    → Room(generation_tasks)   │
│  │   └─ AgnesApi              │  图片文件 generated_images/   │
│  └─ Sub2ApiProvider            │  DataMigrationManager (ZIP)   │
│      └─ Sub2ApiApi             │  ImageSaver (MediaStore)      │
├───────────────────────────────┴───────────────────────────────┤
│ data/network/：executeCancellable、NetworkLoggingInterceptor   │
│ data/local/AppLogStore：512KB 滚动日志（脱敏 + 导出）           │
└───────────────────────────────────────────────────────────────┘
```

分层原则：Provider 只负责调用远端拿图（URL 或字节），Repository 负责编排与持久化，UI 不感知具体提供商；`ImageEntry` DTO 隔离 Room 实体。

## 3. 目录结构

```
app/src/main/java/com/example/genbrush/
├── GenBrushApp.kt                   # Application：客户端、注册表、依赖装配、语言流
├── MainActivity.kt                  # 入口 Activity
├── data/
│   ├── local/
│   │   ├── db/                      # AppDatabase / ImageDao / ImageEntity / GenerationTaskEntity / GenerationTaskDao
│   │   ├── AppLogStore.kt           # 诊断日志
│   │   ├── GenerationTaskStore.kt   # 任务持久化、状态观察与恢复查询
│   │   ├── DataMigrationManager.kt  # ZIP 导入导出
│   │   ├── ImageSaver.kt            # 保存到系统相册
│   │   ├── ImageStore.kt            # 图片文件 + Room 封装 + 旧 JSON 迁移
│   │   ├── ModelCatalog.kt          # 模型清单缓存、合并规则与编解码（纯 Kotlin）
│   │   ├── PreferenceKeys.kt        # 键名、旧键回退与导入合并规则（纯 Kotlin）
│   │   └── PreferencesManager.kt    # 加密偏好
│   ├── network/
│   │   ├── OkHttpExtensions.kt      # executeCancellable
│   │   └── NetworkLoggingInterceptor.kt
│   ├── provider/
│   │   ├── ImageProvider.kt         # 接口 + 通用请求/结果/异常
│   │   ├── AsyncImageProvider.kt    # 可恢复异步提交/查询单任务抽象
│   │   ├── OpenAIModelListApi.kt   # OpenAI 兼容 GET /models（手动刷新用）
│   │   ├── ProviderDefinition.kt    # 元数据与 SizeOption
│   │   ├── ProviderRegistry.kt      # 注册表
│   │   ├── dashscope/               # Provider / Definition / Api / ApiModels
│   │   └── agnes/                   # Provider / Definition / Api / ApiModels
│   └── repository/
│       ├── GenerationCore.kt        # 纯 Kotlin 编排，可 JVM 单测
│       ├── GenerationRepository.kt  # Android 依赖适配 + 输入图编码
│       └── GenerationTaskManager.kt # 应用级任务执行、持久化与重启恢复
└── ui/
    ├── common/ErrorMapper.kt
    ├── components/                  # StudioComponents、ModelPickerSheet、AspectRatioSizeSheet、
    │                                # GeneratingCanvasPlaceholder、SizeOptionParser、ImageResultCard、ErrorResultCard
    ├── gallery/                     # GalleryScreen / GalleryViewModel / FullImageViewerScreen
    ├── imageedit/                   # ImageEditScreen / ImageEditViewModel
    ├── texttoimage/                 # TextToImageScreen / TextToImageViewModel
    ├── tasks/                       # GenerationTasksScreen / GenerationTaskViewModel
    ├── settings/                    # SettingsScreen / ModelManagementScreen / SettingsViewModel
    ├── localization/                # AppStrings / LocalStrings
    ├── navigation/                  # Screen / AppNavigation
    └── theme/                       # Color / Theme / Type / Shape
```

资源：`res/xml/` 下含 `network_security_config.xml`、`file_provider_paths.xml`、`backup_rules.xml`、`data_extraction_rules.xml`；测试位于 `app/src/test/`（12 个 JVM 测试类 / 91 个用例）与 `app/src/androidTest/`（模板）。Room schema 位于 `app/schemas/`。

## 4. 模块职责

### 4.1 入口与依赖装配

| 文件 | 职责 |
|---|---|
| `GenBrushApp.kt` | 初始化 `AppLogStore`、`PreferencesManager`；构建单一 `OkHttpClient`（60s 连接 / 300s 读写 / 360s 调用超时，挂载 `NetworkLoggingInterceptor`，DEBUG 另加 BODY 日志并脱敏 `Authorization`、`X-API-Key`）；构造 `ProviderRegistry(DashScopeProvider, AgnesProvider, Sub2ApiProvider)`、`GenerationRepository` 与应用级 `GenerationTaskManager`，启动时执行任务恢复；配置 Coil `SingletonImageLoader`（内存 25% / 磁盘 2%）；以 `language` / `themeMode` / `dynamicColor` `StateFlow` 驱动全局语言与外观切换 |
| `MainActivity.kt` | `ComponentActivity` + edge-to-edge（随主题同步系统栏外观），从 `application` 取依赖，在 `GenBrushTheme` 中挂载 `AppNavigation` |
| `AppNavigation.kt` / `Screen.kt` | 五个底部 Tab 路由（含任务中心）+ `settings/models` 模型管理路由 + `gallery/image/{imageId}` 详情；通过 `viewModel(factory = ...)` 创建各 ViewModel；协调「同款生成」与「编辑此图」参数回传 |

### 4.2 Provider 层

| 文件 | 职责 |
|---|---|
| `ImageProvider.kt` | `generateTextToImage` / `generateImageEdit` / `supportedSizes` / 可选 `fetchModels(credentials): Result<List<String>>`（仅设置页手动刷新时调用）；定义 `ProviderImage`、`ProviderCredentials(apiKey, baseUrl)`、`ProviderException`（含 `isContentSafety`） |
| `BaseUrlRules.kt` | 用户填写 Base URL 的纯 Kotlin 规则：`normalize` 去空白 / 末尾斜杠并剥掉误粘贴的端点后缀（`/images/generations`、`/models` 等）；`validate` 只放行带主机名的 `https://`，明文 `http://` 返回 `CLEARTEXT` |
| `ProviderDefinition.kt` | id、中英显示名、预设生成/编辑模型（清单种子）、默认模型、`supportsImageEdit`、`supportsModelListing`、API Key 提示、`requiresBaseUrl` + Base URL 提示（自部署网关 / 中转站）、`SizeOption(value = "宽*高", label)`；`isImageModelId()` 过滤上游返回的图像模型 |
| `OpenAIModelListApi.kt` | 三家共用的 OpenAI 兼容 `GET /models` 请求与解析，含 `ModelListException`；DashScope 用 `compatible-mode/v1/models`，Agnes 用 `v1/models`，Sub2API 用用户配置的 `<base>/models` |
| `ProviderRegistry.kt` | 保存注册列表，`resolve(id)` 在未知 id 时回退到第一个注册项 |
| `dashscope/` | `DashScopeProvider` 判断 `isWanModel` 走异步任务，否则走同步多模态接口；`DashScopeApi` 负责三个端点与单次任务查询（兼容旧调用时 5s × 120 次轮询）；`DashScopeDefinition` 维护模型族谓词与各系列尺寸表；`ApiModels` 为 Gson DTO |
| `agnes/` | `AgnesProvider` 用同一 `GenerationRequest` 处理文生图与图编辑；`AgnesApi` 调用 `POST https://apihub.agnes-ai.com/v1/images/generations`；`AgnesDefinition.apiSizeParams` 把内部 `W*H` 反查为 2.5/2.1 的档位值 + ratio，2.0 及未知模型用精确 `WxH` |
| `sub2api/` | `Sub2ApiProvider` 面向 **用户配置 Base URL** 的 OpenAI Images API（`requiresBaseUrl = true`）：同步文生图走 JSON `POST <base>/images/generations`，同步图生图走 `multipart/form-data` `POST <base>/images/edits`；配置检测为支持时，改走 `POST .../{generations,edits}/async` + `GET <base>/images/tasks/{task_id}`。能力探测使用不会创建任务的空请求，结果缓存在 `async_capability_<id>`，修改 Key/地址后失效。响应优先 `b64_json`、其次 `url`；异步结果读取对象存储 URL。`Sub2ApiException` 额外携带 `httpCode` |

### 4.3 Repository 层

生成入口拆成两层，编排分支可在 JVM 单测中直接覆盖：

- `GenerationCore`（纯 Kotlin，无 Android 依赖）：解析当前 provider → 组装凭据（`requiresBaseUrl` 的 provider 在地址缺失时直接失败，不触碰网络、不读取原图）→ 校验 Key 非空 → 调用 provider → 按 `ProviderImage.Remote`（下载 URL）或 `Raw`（写字节）落盘 → 写 start / success / failed 日志。透传 `CancellationException`，其余异常包装为 `Result.failure`。依赖经 `GenerationPreferences`（`apiKey` / `baseUrl`）/ `GenerationStorage` / `GenerationLogSink` 三个接口注入。
- `GenerationRepository`：把 `PreferencesManager`、`ImageStore`、`AppLogStore` 适配成上述接口，并负责 `generateImageEdit` 中把输入图片降采样至 2048px、JPEG 85% 压缩后编码为 `data:image/jpeg;base64,...`（以 suspend lambda 延迟执行，校验通过才解码）。编辑路径 `negativePrompt` 固定为空。
- `GenerationTaskManager`：应用级任务协调器。提交前写 `generation_tasks`，实际协程不依赖 ViewModel；异步提交返回后先把 `task_id` 写盘再轮询。启动时恢复带远端 ID 的活动任务，同步/提交结果不明的任务标记 `UNKNOWN`。Sub2API 仅在提交阶段收到明确 404 时安全回退同步；已接受、超时、轮询失败均不重复生成。异步成功使用任务 ID 作为图片主键与确定性文件名，避免重启恢复重复入库；若远端成功但本地下载/写盘失败，任务保持可恢复并延迟重试，而不是标记终态失败。
- 另提供相册查询、本地路径、删除、收藏等薄封装。

### 4.4 本地存储与诊断

| 文件 | 职责 |
|---|---|
| `ImageStore.kt` | 以 `ImageEntry` DTO 对外；文件存于 `filesDir/generated_images/`；`saveImage` / `saveImageFromUrl` / `saveImageFromBytes`；首次访问时用 `Mutex` 把旧 `metadata.json` 导入 Room 并重命名为 `.bak`；`importEntries` 跳过已存在 id 且要求文件已就位 |
| `GenerationTaskStore.kt` | 任务表统一入口：插入、更新、单任务/最近任务观察、活动任务与终态历史清理 |
| `db/AppDatabase.kt` | Room `genbrush.db`，version 2，`exportSchema = true`，schema 保存在 `app/schemas/`；v1→v2 迁移新增 `generation_tasks`，不改动相册数据，单例懒加载 |
| `db/GenerationTaskEntity.kt` | 持久化任务：本地/远端 ID、提供商、请求参数、异步模式、状态、结果图片 ID、错误、凭据指纹与过期时间；`isRecoverable` 仅对持有远端 ID 的活动异步任务为真 |
| `db/ImageEntity.kt` | `images` 表：`id / fileName / prompt / model / timestamp / type / size / negativePrompt / isFavorite / seed`，`timestamp` 与 `isFavorite` 有索引 |
| `db/ImageDao.kt` | 仅基础 CRUD 与全量 Flow；收藏/搜索/筛选的组合逻辑放在 ViewModel 层 |
| `ModelCatalog.kt` | 纯 Kotlin：`CatalogModel`（id / 来源 / 生成与编辑能力 / 两组独立开关）、`ModelCatalog`（清单 + 上次刷新时间）、手写 JSON 编解码，以及 `ModelCatalogRules` 的种子、旧配置迁移、上游合并、开关、增删、可见列表规则；由 `ModelCatalogTest` 覆盖 |
| `PreferencesManager.kt` | `EncryptedSharedPreferences`（AES256_GCM 主密钥，AES256_SIV 键 / AES256_GCM 值加密）；所有配置按 provider id 命名空间化，兼容旧全局键与 `backend_type`；`catalog_<id>` 存模型清单缓存（首次由预设 + 旧 disabled/custom 键播种，升级只补新增内置项，写回时同步旧键以兼容备份）；`configVersion` 在配置写入时自增；`saveProviderSettings()` 批量写入只发一次信号；`exportAll()` / `applyImported()` 支撑迁移（导入无 `catalog_*` 的旧备份时清缓存重新播种） |
| `PreferenceKeys.kt` | 纯 Kotlin：按 provider id 生成键名（含 `catalogKey`）、`resolveRead` 旧全局键回退、`resolveImported` 把备份映射为最终键值、模型列表分隔符规范化；迁移主逻辑集中于此，由 `PreferenceKeysTest` 覆盖 |
| `ImageSaver.kt` | 保存到系统相册：`inJustDecodeBounds` + 采样防 OOM，Android Q+ 用 MediaStore，低版本用 `insertImage` |
| `DataMigrationManager.kt` | 导出 ZIP：`settings.json` + `metadata.json` + `images/*`；导入时解压到临时目录、拷贝图片、合并元数据、恢复设置，`finally` 清理临时目录 |
| `AppLogStore.kt` | 512KB 滚动 `recent.log`，单条上限 4000 字符；脱敏 Authorization Bearer、api_key、access/refresh token；`exportRecent()` 输出带版本与设备信息的快照 |
| `NetworkLoggingInterceptor.kt` | 记录方法、去掉 query/fragment 的安全 URL、HTTP 状态与耗时；异常时写 error 日志 |

### 4.5 UI 层

- 每个页面遵循 `MutableStateFlow<XState>` + 暴露 `StateFlow` + companion `factory(...)` 的模式。
- `TextToImageViewModel` / `ImageEditViewModel`：维护 prompt、模型、尺寸、`isGenerating`、`elapsedSeconds`；模型列表只来自 `ModelCatalogRules.visibleIds(...)`，不再请求网络；`init` 订阅 `prefs.configVersion.drop(1)` 联动刷新且 `applyDefaults = false`；生成提交给 `GenerationTaskManager` 后只观察 Room 状态，`onCleared()` 不取消应用级任务。`GenerationTaskViewModel` 以 Room Flow 驱动任务中心。
- `SettingsViewModel`：按 provider 加载 API Key、模型清单缓存、默认模型与尺寸；选择提供商、默认模型/尺寸、语言、模型开关及自定义模型增删均即时落盘；API Key 在表单内点击确认保存；`refreshRemoteModels()` 手动调用 `provider.fetchModels` 并只合并新增 id。
- `GalleryViewModel`：`computeDisplayedImages` 在 state 内组合筛选与排序；多选批量删除/收藏；`SaveResult` 为一次性事件，UI 展示后 `consumeSaveResult()`。
- `FullImageViewerScreen`：`HorizontalPager` + 每页独立 zoom state，缩放时禁用翻页；支持保存/分享/删除与回传重新生成、编辑。
- `AppStrings.kt` / `LocalStrings.kt`：ZH / EN 两套文案 + `staticCompositionLocalOf`，`resolveAppStrings` 处理 `system`；`ErrorMapper` 把 `ProviderException` 与常见错误关键词映射为本地化提示。

## 5. 关键类型

| 类型 | 位置 | 说明 |
|---|---|---|
| `ImageEntry` | `ImageStore.kt` | UI / Repository 间 DTO：`id / fileName / prompt / model / timestamp / type / size / negativePrompt / isFavorite / seed`，`type` 为 `text_to_image` 或 `image_edit` |
| `ImageEntity` | `db/ImageEntity.kt` | Room 实体，与 `ImageEntry` 一一对应，互转扩展函数集中在 `ImageStore.kt` |
| `ProviderImage` | `ImageProvider.kt` | `Remote(url)` 或 `Raw(bytes)`；`Raw` 自定义了按内容比较的 `equals` / `hashCode` |
| `ProviderException` | `ImageProvider.kt` | 携带 `code`、`message`、`isContentSafety`；`DashScopeException` / `AgnesException` / `Sub2ApiException` 继承它 |
| `SizeOption` | `ProviderDefinition.kt` | `value = "宽*高"`、`label` 为展示文案；各 provider 通过 `supportedSizes(model)` 返回 |
| `ModelCatalog` / `CatalogModel` | `ModelCatalog.kt` | 每个提供商的持久化模型清单；条目含 id、`BUILTIN`/`REMOTE`/`CUSTOM` 来源、生成/编辑能力与两组独立开关，`lastRefreshedAt` 记录最近一次上游刷新 |
| `ModelSeed` / `ModelCatalogRules` | `ModelCatalog.kt` | 由 `ProviderDefinition` 派生的内置种子；清单播种、旧配置迁移、上游合并、开关与可见列表的纯函数规则 |
| `SaveResult` | `GalleryViewModel.kt` | `Success` / `Error(message)` 一次性事件 |

## 6. 三个提供商对照

| 维度 | DashScope（`dashscope`） | Agnes AI（`agnes`） | Sub2API 中转（`sub2api`） |
|---|---|---|---|
| 端点 | `dashscope.aliyuncs.com` 同步 `multimodal-generation/generation`、异步 `image-generation/generation`、任务查询 `/api/v1/tasks` | `https://apihub.agnes-ai.com/v1/images/generations` | 用户填写的 Base URL（`base_url_sub2api`，仅 HTTPS）：`<base>/images/generations`、`<base>/images/edits` |
| 预设模型 | qwen-image-3.0-pro、qwen-image-2.0 系列、qwen-image-max/plus、wan2.7-image(-pro) | agnes-image-2.5-flash / 2.1-flash / 2.0-flash | gpt-image-2、gpt-image-1.5、gpt-image-2.5-flare / sunburst（均支持文生图与图编辑） |
| 调用方式 | qwen 系列同步；`wan` 前缀走异步提交 + 轮询 | 文生图与图编辑共用同一个 POST | 文生图 JSON；图生图 `multipart/form-data`（`image` 文件字段） |
| 尺寸传参 | 按模型族的固定 `W*H` 档位 | 2.5/2.1 用档位值（1K/2K/4K）+ ratio；2.0 用精确 `WxH` | 精确 `WxH`；`gpt-image-2`+ 额外提供 16 倍数的扩展档位 |
| 图像编辑 | 同步接口内联图片内容项；wan 系列走异步任务 | `extra_body.image` 传 Data URI 数组，`response_format` 必须置于 `extra_body` 内 | `/images/edits` multipart；响应优先 `b64_json`，兼容 `url` |
| 反向提示词 | 文生图支持（`negative_prompt`）；编辑路径为空 | 不支持，请求中忽略 | 不支持，请求中忽略 |
| 默认模型 | `qwen-image-2.0-pro` | `agnes-image-2.5-flash` | `gpt-image-2` |
| 模型列表端点 | `GET /compatible-mode/v1/models` | `GET /v1/models` | `GET <base>/models` |
| 图像模型过滤 | `qwen-image*` / `wan*image*` | `agnes-image-*` | `gpt-image*` / `chatgpt-image*` / `gpt-4o-image*` |
| 额外配置 | — | — | `requiresBaseUrl`：设置页显示 Base URL 行，缺失时拒绝生成 |

新增提供商：实现 `ImageProvider` + 提供 `ProviderDefinition` + 在 `GenBrushApp.onCreate()` 注册；设置页选择器自动列出，配置按 `definition.id` 隔离。自部署网关类提供商设 `requiresBaseUrl = true` 即可复用 Base URL 输入、校验与备份导入导出。

## 7. 核心流程

### 7.1 文生图

```
用户输入 → TextToImageViewModel.generate()
  → GenerationTaskManager：先插入 generation_tasks
  → GenerationRepository / AsyncImageProvider
  → 同步结果落盘；异步任务先保存 task_id，再查询状态
  → ProviderImage.Remote / Raw
  → ImageStore.saveImageFromUrl / saveImageFromBytes → Room insert
  → ViewModel 观察 generation_tasks → UI 渲染结果/错误卡片
```
全程由 `AppLogStore` 记录 generation start / success / failed（含 provider、model、size、耗时相关字段，但不记录提示词正文或密钥）。

### 7.2 取消生成

`stopGeneration()` 取消页面观察并调用 `taskManager.cancelTask()`：取消本地执行协程、任务标记 `CANCELED`。这不会自动取消已经开始的远端任务；任务中心保留“远端可能仍在执行”的说明。`CancellationException` 在 API、`GenerationCore` 与 Repository 层仍被显式重抛。

### 7.3 进程重启恢复

Application 创建任务协调器后扫描活动任务：持有远端 ID 的异步任务按原 `providerId + remoteTaskId` 恢复查询，成功后幂等下载入相册；同步任务和未取得远端 ID 的任务标记 `UNKNOWN`，不自动重提。任务中心“刷新恢复”只补查可恢复任务。Sub2API 保存 Key/地址时检测异步能力，正常生成直接使用缓存，检测后配置漂移仅在明确未创建任务的提交 404 时安全回退同步。

### 7.3 配置联动

设置页是模型清单的唯一写入方：勾选 / 增删 / 手动刷新都通过 `setModelCatalog()` 立即写盘 → `notifyConfigChanged()` 使 `configVersion` 自增 → 生成页 ViewModel 的 `drop(1).collect` 触发 `refreshModels(applyDefaults = false)` → 从 `catalog_<id>` 读取 `visibleIds(...)`、`supportedSizes`、默认模型与尺寸，仅在当前选中项已被关闭时才回退。不再依赖页面重建或 `ON_RESUME` 时机，也不会把用户在生成页临时选中的模型重置为默认值。`save()` 走 `saveProviderSettings()`，一次写入只发一次信号。

### 7.4 相册筛选与排序

`loadImages()` 取 `repository.getGalleryImages()`（`ImageStore.getAllEntries()`），`computeDisplayedImages` 依次应用：收藏筛选 → 类型筛选 → prompt 关键词（lowercase contains）→ 排序（`TIME_DESC` / `TIME_ASC` / `FAVORITE_FIRST`），结果写入 `state.displayedImages`，UI 直接订阅。

### 7.5 数据迁移与日志导出

导出：`DataMigrationManager.exportData` 生成 ZIP（`settings.json`、`metadata.json`、`images/*`），设置同时包含顶层兼容键与所有 `api_key_*` 等命名空间键。导入：解压到 `cacheDir/import_temp_*` → 拷贝图片（跳过已存在文件）→ `importEntries`（跳过已存在 id）→ `applyImported`（由 `PreferenceKeys.resolveImported` 先计算顶层键映射，再用命名空间键覆盖，一次性写入）→ 清理临时目录。日志导出由设置页 SAF launcher 调用 `AppLogStore.exportRecent()`。

### 7.6 手动刷新模型清单

设置页「模型管理」→「从上游获取模型」（仅 `supportsModelListing = true` 的提供商显示）→ `SettingsViewModel.refreshRemoteModels()` 取当前输入框或已保存的 API Key → `provider.fetchModels(credentials)` → `OpenAIModelListApi` 发 `GET /models`（Bearer 鉴权）并解析 OpenAI 格式 `data[].id` → 各 `*Definition.isImageModelId()` 过滤出图像模型 → `ModelCatalogRules.mergeRemote()` 只新增缓存里没有的 id（默认启用）并记录 `lastRefreshedAt` → `setModelCatalog()` 写盘并联动生成页。已有条目的来源与开关不被覆盖，上游暂时缺席的条目也不会被删除；请求失败、返回为空或无可用图像模型时缓存保持原样，界面显示具体原因。

## 8. 构建、签名与 CI

```bash
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # release APK（有凭据才签名）
./gradlew test                   # JVM 单测：API DTO、配置规则、生成编排与任务恢复规则
./gradlew lintDebug              # Android lint（CI 中执行）
./gradlew connectedAndroidTest   # 设备测试（当前仅模板）
```

- `settings.gradle.kts` 在非 CI 环境启用阿里云 Maven 镜像；`FAIL_ON_PROJECT_REPOS` 强制集中管理仓库。
- 依赖版本集中在 `gradle/libs.versions.toml`，Compose 由 BOM 统一；Java 11 兼容；`buildConfig = true`、`compose = true`。
- **签名**：版本库不含任何凭据。`app/build.gradle.kts` 从 Gradle property 或环境变量读取 `SIGNING_STORE_PASSWORD` / `SIGNING_KEY_PASSWORD` / `SIGNING_KEY_ALIAS`，仅在项目根目录存在 `genbrush-release.jks` 且密码可用时创建 release signing config。缺失时构建不报错，release 输出 `app-release-unsigned.apk`。本地凭据放 `~/.gradle/gradle.properties` 或 `-P`；CI 由 secrets 注入。
- **CI**：`android.yml` 在 push / PR 执行 `assembleDebug` + `test` + `lintDebug` 并上传 debug APK；`release.yml` 在 `v*` tag 时校验签名 secrets、恢复 keystore、构建 release 并发布 GitHub Release。`v1.1` / `v1.2` / `v1.3` / `v1.4` / `v1.5` tag 均在；v1.2 于 2026-11-07、v1.3 于 2026-11-09、v1.4 于 2026-11-22、v1.5 于 2026-12-04 发布（asset 均为 `app-release.apk`，V2 签名）。
- **签名证书轮换**：v1.2 使用 2026-11-07 轮换后的新证书，与 v1.1 不同，v1.1 用户无法覆盖升级，需卸载重装；v1.3 / v1.4 / v1.5 沿用 v1.2 证书，v1.2 及以上用户可直接覆盖安装。
- CI 已运行 `lintDebug`（error 阻断构建，warning 不阻断）；未配置 ktlint / detekt，`CONTRIBUTING.md` 已改为实际存在的命令。

## 9. 约定与已知限制

- **约定**：Kotlin DSL + version catalog；Compose 版本不由单个依赖指定；Provider 不碰持久化与 UI；模型族判断与尺寸表归属各 `*Definition`；模型列表统一从 `ModelCatalog` 读取、不由 UI 现算，在线发现只由设置页手动触发且不得覆盖用户开关；新增文案需同时补 ZH / EN；不提交密钥、keystore、`local.properties`；Room 改表结构需提交 `app/schemas/` 新版本并编写 `Migration`。
- **版本号**：`app/build.gradle.kts` 的 `appVersionName` / `appVersionCode` 是唯一来源，`defaultConfig` 与 `BuildConfig.APP_VERSION` 都由它派生；设置页「关于」只读 `BuildConfig.APP_VERSION`，禁止再硬编码。
- Release **不启用 R8 混淆**，`proguard-rules.pro` 保留但未激活。
- `network_security_config.xml` 的 `base-config` 默认禁止明文 HTTP（三家 provider 均要求 HTTPS）；Sub2API 的 Base URL 由用户填写，`BaseUrlRules` 与设置页会直接拒绝 `http://` 并提示改用 HTTPS。将来接入局域网本地端点时应另加 `domain-config` 白名单，不要重新放开全局明文。
- `data_extraction_rules.xml` 仍是模板（含 TODO）；`AndroidManifest` 中 `allowBackup="false"`，因此云备份实际关闭。
- Room 为 version 2，已开启 `exportSchema = true` 并在 `app/schemas/` 保存 v1/v2 schema；后续改表结构需一并提交新版本 schema 并编写 `Migration`。
- 异步恢复仅覆盖 DashScope Wan 与检测为支持的 Sub2API 部署；Agnes、DashScope qwen 同步路径在进程退出后只能保留任务历史并标记结果未知。Sub2API 异步能力默认关闭、需要对象存储且限 OpenAI/Grok 分组，并要求使用提交时的同一 API Key 查询；旧同步请求不能通过新任务接口反向找回。
- 应用未接入 WorkManager/前台服务：强制停止应用后不会继续本地轮询，需下次启动或手动“刷新恢复”；远端异步任务本身仍由服务端继续执行。
- `androidx.security:security-crypto` 使用 `1.1.0-alpha06`（alpha 版本）。
- 依赖装配为手写 Service Locator，无 DI 框架；`FullImageViewerScreen` 与 `SettingsScreen` 直接使用 repository / `DataMigrationManager`，未走 ViewModel。
- Agnes AI、Sub2API 与图像编辑路径不支持反向提示词。模型清单已持久化缓存并支持手动从上游刷新，但**尺寸表与模型族判断仍是硬编码**：新拉到的模型或自定义模型一律回退到默认尺寸档位；上游模型按 id 前缀过滤，若上游改名或代理第三方图像模型，需要调整 `isImageModelId()` 或手动添加自定义模型。
- Sub2API 的 OAuth 订阅链路可能不严格按请求的 `size` 出图（上游对带显式 model/size 的请求有路由限制），接口返回 200 只代表请求成功；应用不额外校验返回图片的实际尺寸。
- JVM 测试覆盖 API DTO、尺寸参数、错误映射、日志脱敏，以及 `PreferenceKeys` 的配置迁移、`ModelCatalog` 的清单规则、`GenerationCore` 的生成编排与 `GenerationTask` 的恢复规则；Room DAO、ViewModel 与 UI 仍无自动化测试，`androidTest` 仍是模板。

## 10. 版本历史

| 版本 | 变化 |
|---|---|
| v1.1 及更早 | DashScope + SD WebUI 双后端，LoRA 选择器，`data/remote/` 远程层，`backend_type` 配置 |
| v1.2 | 移除 SD WebUI / LoRA；引入 `ImageProvider` / `ProviderDefinition` / `ProviderRegistry`；新增 Agnes AI；配置按提供商命名空间化并兼容旧键；新增诊断日志、可取消生成、qwen-image-3.0 支持、发布签名与 CI；版本号 1.2 / versionCode 3，2026-11-07 打 tag 并发布 GitHub Release（签名证书已轮换） |
| v1.3 | 引入持久化模型清单 `ModelCatalog`（按提供商命名空间、旧配置迁移、升级只补新增内置项）；两家 provider 接入 OpenAI 兼容 `GET /models`，设置页手动刷新并只合并新增的上游图像模型；模型开关与自定义增删即时写盘并联动生成页；移除生成页自动拉取与配置变化重置选中模型；`saveProviderSettings()` 合并配置写入；设置页版本号改由 `BuildConfig.APP_VERSION` 单一来源驱动；新增 `ModelCatalogTest`（13 例，共 8 个测试类 / 59 用例）；版本号 1.3 / versionCode 4，2026-11-09 打 tag 并发布 GitHub Release（沿用 v1.2 签名证书） |
| v1.4 | Studio Minimal 界面与交互全面重构：重构浅色纸白/深色暗房炭黑配色、排版与圆角体系；新增应用内 `theme_mode`（跟随系统/浅色/深色）与 `dynamic_color`（默认关闭）持久化，修复暗色冷启动闪白与 Edge-to-Edge 双留白；文生图/图像编辑改为画布优先 + 底部控制坞，新增可视化画幅比例与清晰度抽屉 `AspectRatioSizeSheet`、`ModelPickerSheet`、`GeneratingCanvasPlaceholder`，图像编辑支持长按对比原图与继续编辑；相册升级为真实画幅瀑布流 + 折叠搜索 + 底部悬浮多选坞，看图器重构为全屏纯黑画布与弹簧缩放，修复同款再生成/编辑回传；设置页重构为静态分组列表与行内 API Key 保存，拆分独立 `settings/models` 路由页；新增 `SizeOptionParserTest`（共 9 个测试类 / 65 用例）；版本号 1.4 / versionCode 5，2026-11-22 打 tag 并发布 GitHub Release（沿用 v1.2 签名证书） |
| v1.5（当前代码） | 生成任务持久化与异步断点恢复：Room 升级到 version 2，新增 `generation_tasks` 表与 `GenerationTaskEntity` / `GenerationTaskDao` / `GenerationTaskStore`，编写 `MIGRATION_1_2` 并提交 `app/schemas/2.json`；新增 `AsyncImageProvider`（submit/query-task 契约与 `AsyncCapability` 检测）与 `GenerationTaskManager`（脱离 ViewModel 的轮询、启动恢复、取消与清理）；新增独立 `ui/tasks` 路由（任务列表 + 刷新恢复）；Sub2API 保存配置时探测异步能力并支持手动重测，生成路径只消费缓存结果；Agnes 与 DashScope qwen 同步路径保留历史并标记结果未知；新增 `GenerationTaskTest`（共 12 个测试类 / 91 用例）；版本号 1.5 / versionCode 6，2026-12-04 打 tag 并发布 GitHub Release（沿用 v1.2 签名证书） |
