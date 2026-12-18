# 架构与实现约束

## v1.5：Expressive、多浏览器与本地网页

- `BookmarkItem` 用 `sourceType` 区分 WEB、HTML、MHTML，在线记录保存可空的 `browserPackage`；本地记录的 `url` 为空，引用安全的私有 `localFileName` 和展示名。BookmarkCodec schema 5 迁移旧格式而不改变 UUID、标签、排序与图标。
- `BrowserCatalog` 查询 HTTPS 处理器和 CCT 服务；`BrowserLauncher` 将 Intent 绑定到用户选择的包。显式选择失败只允许同包普通浏览器回退；自动模式才允许跨浏览器后备。Cookie 始终由浏览器管理。
- `LocalPageStore` 从 SAF `content://` 读取，在 IO 线程限流复制、验证后原子重命名；每份最多 32 MiB。导入保留私有副本，编辑草稿保存其文件名，取消/替换产生的未引用文件采用受保护的清理策略。删除收藏后立即释放没有其他引用的已保存文件。
- `LocalPageActivity` 不对外导出；桌面路由和应用入口只传书签 ID，读取当前元数据。HTML 使用仅拦截已选文档的 HTTPS 地址；MHTML 允许原生加载选定私有归档；关闭 JavaScript、内容 URI、通用文件访问与网络请求。链接交给确认对话框，未包含的资源不联网回补。
- ZIP 封装版本 2（兼容读取 v1）包含 `pages/`，预检路径、类型、CRC、大小和文件完整性，恢复分配新文件名；提交失败只清理本次新增且无已提交引用的文件。浏览器 HTML 书签只支持在线链接并显示跳过计数。
- 统一 `MaterialExpressiveTheme`、`MotionScheme.expressive()` 与 `ui/components`；业务页面通过 TonalCard、InteractiveTonalCard、ConnectedChoiceItem、ExpressiveButton 等组合。详见 [设计系统](EXPRESSIVE-DESIGN.md)。

下文 v1.1–v1.4 的演进说明保留历史上下文；当前版本以 schema 6 / ZIP v2 及下文独立文件夹模型为准。

## 数据与事务

`BookmarkItem.id` 是收藏的稳定 ID（新建默认 UUID）。`BookmarkRepository` 使用私有 `bookmarks.json`，通过 Android `AtomicFile` 写入。磁盘提交成功后才发布新的 `StateFlow`，文件损坏时保留原文件并阻止写入，不把读取失败当作空列表。

JSON schemaVersion 为 4，读取兼容旧列表格式和 v1–3 字段；旧数据默认没有标签，读取不改写文件。模型保存图标/私有原图的相对路径、归一化裁切坐标和来源元数据，不把图片写入 JSON 或 SharedPreferences。主应用、透明路由 Activity 使用同一个 Application 容器中的 Repository。

保存顺序为：规范化输入 → 写入新版本图片 → 原子写入元数据 → 解析最终图标并请求桌面更新 → 清理不再引用的图片。应用级 Mutex 将文件写入、元数据和清理串行化；桌面更新失败不回滚已经保存的收藏。

## 图标与并发

- AUTO、CUSTOM、GENERATED 各自独立；切换模式不会删除另一个模式的有效图片。
- URL 变化会使旧网站的自动图片失效，自定义图片继续保留。
- 临时导入图片保存在私有草稿缓存，用户点击保存前不改变书签；文字、原图、预览及裁切坐标可随保存状态恢复。先写入恢复快照再发布编辑完成状态，确保收到完成通知后立即保存或重建也能读取一致坐标。预览丢失但原图仍在时自动重建；新原图草稿丢失时阻止误用旧原图覆盖收藏。
- 自定义原图先校正 EXIF 并限制最长边为 2048 像素，不含桌面留白。保存后与 512 像素最终图标分开版本化存储；再次编辑从原图和坐标生成，不叠加旧裁切。原图 PNG/草稿读写最多 20 MiB，删除和清理保留原子文件恢复族。自由比例、像素 1:1、移动/四角调整及可访问滑块共享同一有界坐标模型。
- 网络请求可取消，有连接、读取及整个发现流程的时间上限。
- 编辑器检查请求的书签、模式和 URL，防止迟到的图片覆盖新输入。
- 批量刷新在网络返回后重新查询当前元数据。如果用户已修改模式、URL 或图片版本，跳过该结果。
- 每个收藏有独立刷新状态并防止重复请求；批量显示完成数/总数与结果摘要。图标落盘成功后，即使已固定桌面拒绝更新也反馈为“桌面同步待重试”，不误报为下载失败。失败不会覆盖来源 URL 和最近成功获取时间；界面时间指图标获取成功，不代表启动器重绘。
- 保存后的图标补全在当前 ViewModel 生命周期内异步执行。进程或页面被结束时任务可被取消，不承诺退出应用后持续下载；收藏仍保持 AUTO 并使用可用缓存或生成图标，之后可手动重新抓取。
- 图标请求先按矢量/声明分辨率安排有界预算，下载后按真实源像素比较；ICO 以实际解码成功的帧为准，SVG 视为可缩放。找到 512 像素原图或 SVG 才提前结束，否则保留最好回退；总截止时间耗尽也不会丢弃已获得的图片。来源标签显示原图尺寸，而不是统一输出尺寸。
- HTML 声明之外，以最终跳转页的 origin 尝试标准 Apple Touch Icon、precomposed 和 favicon；三条根路径保留请求预算，每批候选最多 12，整个流程按图片 URL 去重。子页面没有取得可用图标时额外读取一次站点首页；未发现 Manifest 声明且图标不足 512 像素时，依次尝试 `/manifest.webmanifest`、`/manifest.json`，取得高清图标即停止。
- 总截止时间保持 25 秒，公开域名的直接获取阶段最多 18 秒，为 Google S2 兜底预留 7 秒。直接获取失败或最佳图标不足 192 像素时向 S2 发送域名（不包含路径、参数、片段或端口），本地名称与 IP 不发送；S2 优先请求 512 像素，实际尺寸不足时在原有截止时间内依次尝试 256、128，并保留实际尺寸最大的图标；来源标注第三方和实际尺寸，仅实际尺寸不足 192 像素时标注低清回退。直接获取已有至少 192 像素的图片时即使后续超时也不访问 S2；S2 只有实际尺寸更大时才替换原图。
- 所有图标收敛为 512×512 adaptive layer。透明图片或四边完全相同的纯色底图片按实际主体像素半径映射到 66/108 安全圆，去除重复外边距；不透明复杂边缘图片仍按整张矩形对角线适配，保留角落细节。Manifest maskable 的 80% 安全圆只映射一次，避免重复缩小。预览显示中心 72/108 可见区域，和桌面使用同一 layer。图片缺失或损坏时始终可生成替代图标。
- Full Canvas 预览显示完整 layer，桌面预览只显示其中心可见区域；安全区蒙层、圆形/圆角虚线及网格均为 UI 绘制，不会写入保存图片。

网络仅请求 HTTP(S)。HTML/Manifest 至多 512 KiB，HTML 读到 head 结束即停止；单个图片至多 5 MiB。图片响应缺失 MIME 或为 `application/octet-stream` 时依据文件签名校验，其他声明仍须与内容匹配；HTML 验证页不能作为图片。解码前检查签名、MIME 和尺寸，拒绝边长超过 4096 的图片。SVG 拒绝外部引用、脚本、DOCTYPE/实体等不安全内容，并限制结构复杂度。ICO 目录和帧数据先检查边界，再按分辨率尝试解码。

## 桌面与浏览器

每次请求固定都分配独立 UUID。`ShortcutInfo.extras` 记录所属收藏 ID，显式 `ShortcutRouterActivity` Intent 只携带收藏 ID。路由读取最新配置，再通过 `BookmarkWindows` 打开对应窗口。更新、停用及导入恢复均查询系统的已固定列表，按收藏 ID 分组，缺少元数据的旧图标沿用其系统 ID。同一收藏的图标只渲染一次，原地批量更新。取消请求和移除图标无需清理本地映射。删除收藏会停用全部对应入口，即使启动器未及时同步，路由也无法打开已删除的网址。

`requestPinShortcut()` 返回 true 表示系统接受请求，仍需用户在启动器中确认。`updateShortcuts()` 返回 true 表示平台接受更新，并不能保证 OEM 启动器已经立即重绘；限流或拒绝时提供重试入口。

在线收藏以独立的 `BookmarkWindowActivity` document task 为根，任务匹配键是收藏 UUID，不是可编辑的网址；不同收藏即使网址相同也分开，重复打开同一收藏复用任务卡片并读取最新保存的网址和浏览器。Custom Tab 位于该根之上，返回关闭网页时移除空窗口；应用的 launcher task 保持独立，MainActivity 使用 singleTask，点击应用图标时也会清理旧版本遗留在主界面之上的网页。旧桌面入口仍经透明路由转发，路由不使用应用主任务的 affinity。普通浏览器可能按其自身规则合并窗口。

优先选择 Chrome 的 Custom Tabs 提供者，否则使用其他提供者，最后退回可处理网址的系统浏览器。不创建 WebView，也不使用隔离的临时浏览会话。应用无权读取浏览器 Cookie。

## 外观状态与颜色

- `ui/theme/ThemePreferences` 将主题模式、动态配色开关、精选色板和首页布局写入独立的 `appearance` SharedPreferences，通过 StateFlow 在 Activity 中收集；不参与书签 JSON、图片存储或编辑草稿事务。
- 五套明暗色板由 Material Color Utilities 0.3.0 的 HCT / `SchemeTonalSpot`（标准对比度）生成静态令牌，包含五级表面容器；应用没有新增依赖。Android 12+ 开启动态配色时使用系统方案，较旧系统回退至已选色板。
- 图标色调只在 UI 层后台采样，每张图最多读取 24×24 个像素，忽略透明和近中性色；不修改、不回收调用方 Bitmap，不建立无界图片缓存。卡片、徽章和预览以 16% 为目标染色，并在需要时降低比例，保证正文色的对比度至少 4.5:1。
- 首页的列表和双列网格共用有稳定 key 的 LazyVerticalGrid；统计、搜索、空状态和刷新反馈跨越所有列，无刷新时不生成占位行。字体缩放达到 150% 后自动使用单列卡片，不改变已保存的布局偏好。
- 字体直接使用 Material 3 `Typography()`：页面标题 `titleLarge`（22/28sp）、收藏与预览标题 `titleMedium`（16/24sp）、分区标题 `titleSmall`（14/20sp）、正文 `bodyMedium`（14/20sp）、辅助文字 `bodySmall` / `labelMedium`（12/16sp）；输入框和交互标签保留组件默认字级。保留系统字体缩放，不通过压小字或禁用最小触控区域换取密度。
- 小型顶栏使用 64dp 标准高度；首页边距 16dp、项目间距 8dp，列表卡片内纵向边距 8dp。编辑器预览选项按行换行，裁切尺寸和位置各为一对滑块；按钮、芯片和图标操作保留至少 48dp 触控区域，内容随字体增长并可滚动。URL 提示仅在聚焦或错误时显示，字段错误始终保留。
- `CompactUiPreviews` 仅进入 debug 变体，覆盖 360dp 列表/网格/深色/编辑器、320dp 与 200% 字体、外观设置及裁切。`EditorWindow` 在 Layoutlib 中直接渲染内容，运行时仍使用原生 Dialog 和相同返回/放弃编辑逻辑。
- `ThemePreferencesTest`、`PaletteContrastTest`、`IconAccentTest` 验证偏好恢复、色彩对比度和采样边界；`AppearanceInteractionTest` 验证外观面板、双列布局与小屏首屏操作。

## 独立文件夹与多标签分类

- `LibrarySnapshot(bookmarks, tags, folders)` 是 Repository 唯一的状态源，收藏与标签目录在同一个 AtomicFile 中提交。`BookmarkItem.tagIds` 引用稳定的标签 ID；目录允许空标签，最多 2000 项，名称去首尾空白、1–40 字符、忽略大小写唯一，元数据总量仍限 4 MiB。旧 `bookmarks` 只读投影始终读取同一快照。
- `LibraryTags.filter` 统一首页与批量全选的范围：名称/网址/标签名称的普通搜索，再与所有选中标签取交集；「无标签」是独立虚拟筛选，不写入目录。新建收藏继承当前选中标签，多选时固定搜索和筛选。
- 编辑器、单项和批量标签面板保存新增/移除差量；持有应用锁后应用于最新记录，不覆盖并发添加的标签、迟到抓图或其他字段。新标签名称先暂存，保存时匹配最新目录；取消不创建目录。删除标签只移除关联；纯标签操作不改变图像版本或请求桌面更新。
- 查询、筛选、多选、标签面板与编辑草稿保存在 SavedStateHandle，旋转或进程恢复后剔除不存在的 ID；冷启动显示全部收藏。界面临时状态不进入备份。卡片没有标签时不增加行，有标签最多显示一行及「+N」，触控区域保留 48dp。
- `BookmarkFolder(id, name, parentId)` 与 `BookmarkTag` 是独立实体。收藏通过唯一可空 `folderId` 存放，`tagIds` 继续为多选分类；schema 6 同时保存两个目录。旧 schema 1–5 不猜测目录意图：标签与关联原样保留，`folderId=null`。同级文件夹名称忽略大小写唯一，父 ID 必须存在，循环及悬空引用拒绝。移动只改变位置；删除子树将其中收藏移到未归档，不改变标签。
- `FolderRoute` 独立于 `TagFilter`，null 路线表示目录索引，`FolderRoute(null)` 表示未归档。收藏页跨目录，详情显示直接子目录和直接收藏；标签筛选始终在当前路线内生效。返回沿 parentId 向上，页签重复选择回索引；切换页签保存最近详情及其独立查询、标签、来源筛选。批量操作与整理冻结当前目录范围，恢复时重新校验成员。

## 紧凑标签与输入提交

- 收藏标签按文本宽度和可用宽度计算可见数量，超出部分显示 `+N`；标签选择使用最小 120dp 自适应多列网格，150% 及以上字体退为单列。名称使用 Material 3 labelMedium，管理行用 bodyMedium 并同行显示全库数量，触控单元仍至少 48dp。
- 标签编辑与管理共用搜索/添加输入组件；输入实时筛选，IME Search、实体 Enter 和数字键盘 Enter 只确认搜索并收起键盘，＋才显式添加。组词期间禁用添加与保存，忙碌期间禁用重复提交；＋成功清空并恢复焦点，失败保留输入。
- `TagEditorUiState.pendingName` 和管理输入分别作为面板唯一的查询/待添加状态，通过既有 SavedStateHandle 键恢复。编辑面板保存时仍校验、去重并添加剩余文字，界面提示「保存时添加/选择」；纯筛选与批量移除只搜索，不把查询提交为名称。收藏编辑器只暂存标签草稿，随收藏保存后写入目录；管理中＋直接创建，只有成功后清空。关闭管理丢弃未提交的输入。
- 已选标签和待新建标签保持可见，× 用独立 48dp 按钮取消本次选择；已有标签的移除使用幂等回调，关联随保存提交。点选和移除清空查询，避免保存时重新加入取消的项。标签目录的全局删除仍由管理面板确认。
- 标签输入字段只属于界面状态；现有 mutationMutex、Repository 原子提交与 TransferGate 继续保护标签更新。文件夹保存使用独立 busy/error/draft，不借用标签状态。

## 排序与手动整理

- 首页 `BookmarkDragState` 在网格容器持有长按手势，列表和双列网格共用；根据稳定 ID 命中和换位，避开菜单与标签触控区。移动期间仅更新 inline 草稿、保留视口锚点，靠边按帧自动滚动；短按和普通滑动沿用原交互。更多菜单提供多选入口，TalkBack 可直接上移/下移。
- 首页长按草稿从当前显示顺序初始化，松手一次原子保存后再切手动排序。取消、无移动、恢复原位均不写入；保存失败丢弃预览并提示。inline 草稿不进入 SavedStateHandle，避免重建时恢复一个不存在的手势。

- `LibraryOrdering` 将搜索/标签筛选与展示排序组合；收藏默认添加时间降序，标签默认名称升序。时间/数量支持升降序，名称使用系统语言的 Collator 并忽略大小写；同值保持原手动位置。标签数量从全库统计，虚拟筛选固定在前。
- `SortPreferences` 独立保存在本机 `sorting` SharedPreferences，与外观和备份分离。切换自动排序不改仓库顺序；未知配置恢复默认值。ZIP 使用已保存的数组顺序，HTML 按真实目录层级导出在线网址并保留同目录内收藏相对顺序；恢复外观不会覆盖排序方式。
- 收藏、标签、文件夹数组分别保存手动顺序。文件夹排序设置独立于标签；NAME/COUNT/MANUAL 只影响各自展示，COUNT 统计当前目录直接收藏。同级或搜索范围整理只填回可见槽位，隐藏项目不变。
- 独立单列整理界面使用 Compose 手柄拖拽、边缘自动滚动、上移/下移菜单和无障碍动作，保持 48dp 触控区域。自动排序不开放独立整理入口，多选和整理互斥。完成才提交，取消不改元数据；保存期间禁用退出与重复提交。
- 整理草稿仅将目标、基础 ID 顺序、范围 ID 顺序及筛选条件放入 SavedStateHandle，恢复时验证成员和基础顺序；不保存图片或完整记录。应用锁、Repository 锁及 TransferGate 代际共同保护提交，按 ID 读取最新记录后只交换位置，不改变更新时间、图像版本或桌面入口。结构变化让草稿失效，独立整理落盘失败保留可重试草稿。

## 手动导入导出

- `transfer/TransferManager` 管理系统文档 URI、私有准备缓存和批量事务；`TransferViewModel` 只保存缓存 token、阶段及用户选项，不把图像或整份备份放入 SavedStateHandle。预览/提交状态发布前先更新恢复状态；旋转保留操作，进程中断仅恢复已完整准备的预览或导出文件。
- ZIP 清单标识 `format=WebShortcutsBackup`、`formatVersion=2`、应用版本、导出时间和缺失图像数量。收藏数据为 BookmarkCodec schema 6，完整保存空文件夹、父子层级、唯一 folderId、标签与多选 tagIds；兼容旧版本。外观与被引用的安全图片/本地网页也一起校验、恢复。归档路径不会直接写到应用数据目录。
- HTML 用 jsoup 流式读取 Netscape 书签，解码 BOM/声明字符集，不执行脚本、不加载资源。规范化完整 URL 去重并保留路径、查询与 fragment；新 URL 首次有效出现决定文件夹，后续重复不创建空目录。源 H3/DL 结构生成父子文件夹；根网址按规范化主机名分组（移除 www.，保留其他子域名）。不从非标准 TAGS 属性生成标签。名称最长 40 字符，过长名称用稳定标记缩短；无效网址跳过。HTML 导出递归真实目录结构，标签只存 ZIP。
- HTML 分组默认开启，切换进入 GROUPING 阶段，预览与提交使用同一映射。新建目录只在确认导入的元数据事务中提交。文件夹和标签数量各自校验，4 MiB 编码上限维持。ZIP 不受自动分组开关影响。
- HTML 目标使用 `FolderDestination.Existing(id)` 或 `New(name,parentId)`，选择器显示完整路径。同级名称可复用，目标下再保留源层级/域名；关闭分组时直入目标或未归档。URL 已存在时合并保留原文件夹和标签，包括同 URL 多个本机账号，不创建无用目录。
- `destinationFolder` 持久化真实 ID 或待创建名称，恢复时校验父级和目标；已删除目标要求重选，重命名保持 ID。取消、空 HTML、超限或提交失败不留下新目录。新导入清空旧选择。
- 预览分别统计收藏、文件夹与标签，不把新增目录误报为标签。ZIP 合并按目录 ID/同级名称映射父子结构、按标签 ID/名称合并标签；重复收藏保留本机 folderId，只补标签。超限时分别校验合并和替换可用性，编码总量校验保留。
- ZIP 按 ID 去重；全量替换恢复整份目录/标签/收藏。HTML 按 URL 去重；「替换收藏」保留本机两个目录，新收藏位置由本次导入决定，同 URL 原有多账号标签取并集，避免丢失分类。图片恢复使用新私有路径，元数据一次原子提交，失败保持原库及其图片；导入成功后再清理未引用文件。
- `TransferGate` 的会话租约暂停收藏修改，并递增进程级代际。刷新在请求前与写入锁内检查代际，防止同 ID/URL/版本的旧请求在恢复后覆盖图片。导出快照与图片读取共用应用级 mutationMutex，外部文档写入发生在快照准备后。
- 外观使用 AppContainer 中的同一实例，在收藏提交后按选项同步落盘并更新 UI，失败单独反馈。提交后只协调已存在的桌面快捷方式：保留的恢复并更新，移除的停用，新设备不会自动固定。启动器拒绝不回滚收藏。
- 上限：收藏 2000 条；HTML/收藏 JSON 4 MiB；图标 5 MiB、原图 20 MiB；ZIP 压缩文件与实际解压总量各 256 MiB。已有收藏读取失败时继续执行现有原文件保护，不把错误当空列表导出或导入。

## 构建与验证

- Gradle Wrapper 8.13 的脚本和 JAR 来自 Gradle 官方 v8.13.0 标签。
- JDK 17 / AGP 8.13.2 / Kotlin 2.2.21 / compileSdk & targetSdk 36 / minSdk 26。
- CI 执行 debug 构建、JVM/Robolectric 测试、Lint、R8 release 构建与 Android 35 仪器测试。
- PR 不分发密钥、不自动发布商店版本，也不自动合并。

官方参考：

- [AGP 8.13 兼容性](https://developer.android.com/build/releases/agp-8-13-0-release-notes)
- [Compose BOM](https://developer.android.com/develop/ui/compose/bom)
- [创建快捷方式](https://developer.android.com/develop/ui/compose/system/shortcuts/creating-shortcuts)
- [管理与更新快捷方式](https://developer.android.com/develop/ui/compose/system/shortcuts/managing-shortcuts)
- [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photopicker)
