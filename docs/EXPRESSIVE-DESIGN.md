# Material 3 Expressive 设计契约

本文件规定 WebShortcuts 的基础主题、表面色阶、组件场景边界与表达性动效规则。按主题、组件规则、动效、语义组件的顺序集中实现于 `core/designsystem/{theme,rules,motion,widget}`；既有 `ui/theme` 和 `ui/components/ExpressiveComponents.kt` 保留兼容入口并复用这些规则。新的文件夹与导入控件组合集中封装的组件，不在业务页面定义圆角动画、按钮变形或分段色值。

## 1. 官方实现与版本

采用稳定版 `androidx.compose.material3:material3:1.5.0` 官方 Compose 实现，启用 `MaterialExpressiveTheme`、`MotionScheme.expressive()`、`MaterialShapes`、`ButtonGroup`、`ToggleButton`、`SegmentedListItem`、`ContainedLoadingIndicator`、`LinearWavyProgressIndicator`、`IconButtonDefaults.shapes()`、`HorizontalFloatingToolbar`、`LargeFlexibleTopAppBar` 与 `MediumExtendedFloatingActionButton`。实验性注解集中收敛在组件层内部，不向业务页面扩散。全应用使用 `AppSymbols` 中的官方 Material Symbols Rounded 矢量路径，移除 `material-icons-extended` 依赖；来源及 Apache 2.0 许可随 APK 的 `assets/licenses/material-symbols.txt` 分发。

## 2. 统一基础主题与表面层级（`Theme.kt`）

`WebShortcutsTheme` 统一提供 `ColorScheme`、`AppTypography`、`AppShapes`、`MotionScheme.expressive()` 以及语义化表面层级 `AppTheme.surfaces`（`AppSurfaces`），完整兼容跟随系统／浅色／深色、Android 12+ 壁纸动态色彩与五套 HCT 精选色板：

| 表面 / 角色 | 浅色模式映射 | 深色模式映射 | 适用场景 |
| --- | --- | --- | --- |
| `AppTheme.surfaces.canvas` | `surfaceContainer`（温润有色阶画布） | `surface`（深邃墨黑画布） | 首页、全屏编辑器、手动整理页与 `ExpressiveModalSheet` 底层背景 |
| `AppTheme.surfaces.card` | `surfaceContainerLowest`（纯净白卡） | `surfaceContainerHigh`（丝绒抬升容器） | `TonalCard`、`InteractiveTonalCard`、未选中连体项、胶囊搜索框 |
| `AppTheme.surfaces.inset` | `surfaceContainerLow`（内嵌微凹底面） | `surfaceContainerLow`（深陷内衬底面） | 卡片内部次级说明区、`ExpressiveTextField` 常态填充、前导图标底座 |
| `AppTheme.surfaces.elevated` | `surfaceContainerLowest` | `surfaceContainerHighest` | `ExpressiveAlertDialog`、裁切工作台模态窗 |
| `AppTheme.surfaces.scrolledBar` | `surfaceContainerHigh` | `surfaceContainer` | 滚动吸顶后的 `TopAppBar` |

字体保留系统字体与 CJK 回退，`display` / `headline` / `titleLarge` 使用 `SemiBold` 与微负字距（`-0.15sp` 至 `-0.5sp`）。`AppTypography` 定义全部 15 个 Emphasized 字阶，只提升字重，保持对应普通字阶的字号、行高与字距；每个卡片或区域仅强调一处标题/选中标签。全部保留系统 `sp` 缩放。`AppShapes` 提供 `largeIncreased=20dp`、`extraLargeIncreased=32dp`、`extraExtraLarge=48dp`；间距统一使用 `AppSpacing`。

## 3. 组件场景规则（`ExpressiveComponents.kt`）

| 场景需求 | 封装组件 | 设计规则 |
| --- | --- | --- |
| 独立内容舞台、图标预览、文件说明、结果摘要、精确滑块 | `TonalCard` / `ExpressiveNoticeCard` | 默认使用 `surfaces.card`；支持 `inset` 内嵌层与 `accentTint` 图标动态微染色，严禁多层边框卡片套娃 |
| 首页网站卡片（列表 / 双列网格） | `InteractiveTonalCard` | 统一管理按压微缩与圆角收拢、多选高亮、长按语义与内部独立菜单点击 |
| 同组设置、打开浏览器、标签管理、排序与备份导出 | `ConnectedGroup` + `Connected*Item` | 封装官方 `SegmentedListItem`，首尾 24dp、中间 4dp、选中为胶囊；前导底座按外圆角减内边距计算 |
| 互斥筛选与模式切换（来源、图标模式、预览遮罩、比例、合并/替换、升降序） | `AppConnectedChoices`（兼容 `ExpressiveConnectedChoices`） | 官方 `ButtonGroup` 和 `ToggleButton` 管理按压扩展与状态形状；每组至多 5 项，150% 以上大字体自动换行，保持单选语义 |
| 多选与可移除标签筛选 | `ExpressiveFilterChip`、`ChoiceChipSurface` | 保留独立移除热区（≥ 48dp）与按压/选中形状响应 |
| 主操作 / 次级操作 / 辅助操作 / 工具栏图标 | `ExpressiveButton`、`ExpressiveTonalButton`、`ExpressiveTextButton`、`ExpressiveIconButton`、`ExpressiveTonalIconButton`、`ExpressiveExtendedFab` | 全部接入官方 `shapes` 按压变形与弹簧显隐 |
| 搜索与表单输入 | `ExpressiveSearchBar`、`ExpressiveTextField` | 统一胶囊搜索框焦点边框过渡与圆角内衬输入框 |
| 弹窗、底部面板与主题徽章 | `ExpressiveModalSheet`、`SheetHeader`、`ExpressiveHeroEmblem`、`ExpressiveAlertDialog` | 底部面板统一 `canvas` 底色与胶囊拖拽条；徽章采用官方 `MaterialShapes.Cookie9Sided` |
| 真实任务加载与进度反馈 | `ExpressiveLoading`、`ExpressiveProgressBar` | 封装 `ContainedLoadingIndicator` 与 `LinearWavyProgressIndicator`，仅在任务执行期间启用 |
| 收藏/文件夹顶级导航与标题 | `AppLibraryBar`、`AppLibraryTopBar`、`AppLibraryScaffold`、`AppLibraryActions` | 底部 `HorizontalFloatingToolbar` 胶囊和独立新增按钮预留布局空间；页签有 Tab/selected 语义；紧凑高度与大字体自动适配标题；业务只传语义与回调 |
| 目录就地管理 | `AppFolderIndex`、`AppDirectoryTrail`、`AppDirectoryMenu`、`AppFolderOperation` | 同一目录中点击进入、长按松手操作、继续移动拖拽；不再复制一份管理列表。深层路径保留根入口并折叠祖先；弹窗只处理输入、目标选择和删除确认。 |
| 拖拽与上下文菜单 | `AppFolderDragViewport`、`AppSpringFolders`、`AppContextMenu` | 原容器始终拥有手势；悬停展开不改变当前路由，手指离开时按实际落点提交。长按空白区只响应未被子控件消费的按下；TalkBack 可调用菜单与同级移动。 |
| 导入目标、空目录 | `AppFolderPicker`、`AppFolderDestination`、`AppEmptyFolder` | 文件夹独立于标签，选择器按真实 ID 与完整路径显示；导入选择器保持事务性弹层，搜索或暂存新名称不会创建目录；确认导入后落盘；详情空状态与无搜索结果区分 |
| 导入主按钮、统计与辅助信息 | `AppImportButton`、`AppTransferText` | 用语义角色确定层级，不向业务暴露颜色、形状、字阶或动画参数 |

## 4. 表达性动效边界

空间几何变化统一采用 `MaterialTheme.motionScheme.fastSpatialSpec()`；色彩与不透明度变化统一采用 `fastEffectsSpec()`，避免颜色超调闪烁。

- **按压**：胶囊按钮与图标按钮使用官方 shape morph；`InteractiveTonalCard` 圆角收拢至 `16.dp` 并伴随 `0.986f` 触感微缩；分段胶囊收拢至 `10.dp`。
- **选中**：连体列表保留官方选中过渡与胶囊形状；连贯按钮组由官方 ToggleButton 状态形状和 ButtonGroup 宽度扩展共同响应；多选/拖动卡片使用 `tertiaryContainer` 层级；色板圆盘选中时变形为圆角方章并弹出勾选徽标。
- **拖动**：`appBookmarkPlacement` 将跟手位移、抬起缩放与其他单元让位统一封装；位移跟随指针，缩放和让位使用空间弹簧，通过容器颜色与缩放表达抬起，不手写阴影造层级。
- **加载与进度**：仅在读取、导入、抓取图标或提交备份时展示多边形形变加载器或波浪进度条，静止态零循环动画。
- **弹层出现**：模态窗使用 `expressiveEntrance()` 轻微缩放与淡入进场，稳定后保持静止。
- **系统无障碍**：`motion/AppMotion.kt` 从 Compose 的 `MotionDurationScale` 读取系统动画比例；关闭动画时统一将空间弹簧降为 `snap()`，颜色/透明度继续使用效果弹簧并遵守系统比例。所有交互热区不低于 `48dp`。

## 5. 实施范围

本轮迁移了共享字阶/形状/间距、连贯选择、列表几何、拖动效果和全应用图标，新增文件夹浏览与就地操作、底部胶囊导航、上下文新增操作与导入语义控件。页面结构参考 Next Player 的目录与顶级导航模式，以本项目组件和主题独立实现。既有业务页面的剩余布局仍经兼容入口使用原共享组件；本轮未重写全部历史页面为 `feature/*`。后续新增业务应直接组合 `core/designsystem/widget`，保持同一套主题、规则和动效策略。
