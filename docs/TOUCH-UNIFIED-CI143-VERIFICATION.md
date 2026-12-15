# CI #143 触控收藏改造：本地验收记录

验证日期：2026-12-15（Asia/Shanghai）。交互定义见 [TOUCH-UNIFIED-CI143.md](TOUCH-UNIFIED-CI143.md)。

## 基线与范围

- 基于 [Android CI #143](https://github.com/akuma-homura/WebShortcuts/actions/runs/49168652540) 对应提交 `70c2e38153fb057b9131579204c1ff08a3cca5f4` 的后续分支。
- 改造起点为 `feat/import-auto-grouping` 的 `22bacf417dd401097dd3d7f86112e82f643b5667`，已经验证 #143 提交是其祖先。保留这条分支中的层级 HTML 导入、自动分组、ZIP 备份和既有设计系统。
- 工作分支：`feat/touch-unified-ci143`。本记录描述本地验证结果；远程构建、回归及 Android 35 设备结果以 [PR #24](https://github.com/akuma-homura/WebShortcuts/pull/24) 最新提交的检查为准。

## 已执行结果

| 验证 | 结果 |
| --- | --- |
| JVM / Robolectric 全量回归 | 54 个测试类，452 项通过，0 失败、0 错误、0 跳过 |
| Android Lint Debug | 0 错误，59 条警告；涉及依赖版本、旧目标 API、API 使用建议、组件参数及未使用资源 |
| Debug APK | 构建成功，`apksigner verify` 成功 |
| Release APK | R8 压缩与构建成功，产物未签名 |
| Android 设备测试 APK | 编译、打包成功；构建成功不代表设备测试已执行 |
| 发布保护脚本 | 15 项通过 |
| APK 实际权限 | Debug 和 Release 均检查通过：有网络权限，没有广泛存储或媒体读取权限 |
| 差异格式 | `git diff --check` 通过 |

全量测试已包含新交互和数据规则的用例：网页与文件夹拖动、手指落点、重复标签目标、取消拖动、固定整理栏、原子建夹并移入、位置与标签独立、撤销冲突保护、文件夹移动菜单，以及跨父目录搜索时的同级排序。四个拖拽测试类合计 26 项，属于上述 452 项的一部分。新增的快速松手用例已确认旧实现会保存过时位置，修复后按最终槽位提交或取消。

首轮发现的三处问题已在最终全量重跑中消除：编译期间更新的目录排序代码需要重新编译；浏览器草稿测试在重置 Main 调度器前需要等待 ViewModel 任务结束；新建文件夹弹窗测试沿用仓库已有的 320dp Robolectric 配置，避免平台对话框测量不收敛。没有删除或跳过失败用例。

## 构建环境与复现

使用 Temurin JDK 17、Gradle 9.3.1、Android 37 编译平台及 Build Tools 36.0.0。Robolectric SDK 按仓库脚本中的校验清单准备。首轮强制重跑了全部 129 个任务；体验补丁的最终本地构建共 129 个任务，其中 48 个执行、4 个来自缓存、77 个保持最新，构建成功。

```bash
./gradlew --no-daemon --rerun-tasks --continue --max-workers=2 \
  -Pkotlin.compiler.execution.strategy=in-process \
  :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
python3 -m unittest discover -s .github/scripts/tests -v
```

测试报告位于 `app/build/reports/tests/testDebugUnitTest/`，JUnit XML 位于 `app/build/test-results/testDebugUnitTest/`，Lint 报告位于 `app/build/reports/lint-results-debug.html`。

权限验证读取 Build Tools 36.0.0 的 `aapt dump permissions` 输出。Debug 与 Release 都只声明网络权限及 AndroidX 的应用内部非导出接收器权限，没有 `READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`、`MANAGE_EXTERNAL_STORAGE` 或 `READ_MEDIA_*` 权限。

## 本地体验补丁安装包校验

以下校验值对应体验补丁 `478a934` 的本地构建。后续设备测试规则调整会改变测试 APK；可安装的仓库签名包及最终设备结果以 PR 最新成功 CI 的产物为准。

| 产物 | 字节数 | SHA-256 |
| --- | ---: | --- |
| Debug APK | 16,569,681 | `e91a62a19753761e06353e982bdc6fcba9bc7163a54df66b1bfc9979c5df16f2` |
| 未签名 Release APK | 3,203,839 | `1f6d86c65e783e52fca2afb1554e2563a58c9a0c54a06c6fb3c5ad74f8c8d49f` |
| Android 测试 APK | 1,589,261 | `9b9356b930a815da2f774e3ffc68e85d595ef03b80aba638c77b62cf11fbe2fc` |

Debug 产物为本地调试签名体验包。正式覆盖升级继续使用仓库原有签名链，版本号和发布配置保持原值。

## 设备验收方式与范围

本地容器没有 `/dev/kvm`。Android 35 x86_64 软件模拟器在 8 分钟内未能完成启动，已停止，因此本地不产生设备测试通过记录或设备截图。仓库 Android 35 CI 使用硬件加速模拟器执行设备测试，并上传交互截图和报告。测试用例覆盖文件夹嵌套、上移、顶层、取消及长按多选；真实物理设备的 IME、触感与 TalkBack 人工体验仍应按交互文档验收。

基线 `8b9713a` 的 [CI #164](https://github.com/akuma-homura/WebShortcuts/actions/runs/49547277987) 已在远端通过：442/442 JVM 回归、71/71 Android 35 模拟器测试，并生成 33 张截图。体验补丁 `478a934` 的 [CI #165](https://github.com/akuma-homura/WebShortcuts/actions/runs/49549324985) 构建与 452/452 JVM 回归通过，远端 Lint 为 0 错误、68 条警告，比本地多出的 9 条均为在线依赖版本建议。

CI #165 的设备测试为 74/75，通过的用例包括新增文件夹拖动和原地长按多选。唯一失败在 `LargeFontRule` 的准备阶段：相邻用例反复设置和恢复系统字号时，目标配置仍为 1.0，尚未进入要求 2.0 的测试主体。已将字号规则改为类级 `@ClassRule`：整组开始前等待系统达到 2.0，每个测试依然创建独立 Activity 并严格核对字号，整组结束后在 `finally` 恢复原值。三个测试主体和 2.0 验收标准保持完整。已复核 35 张设备截图，编辑首屏、标签入口、当前目录筛选及文件夹拖动反馈均符合交互定义。

最终验收仍要求 PR 最新提交的完整构建、回归与 Android 35 设备检查通过；旧头结果不能替代新头验证。

## 撤销范围

已提供撤销：网页移动、文件夹移动、批量移动、拖放加标签、拖放建夹并移入。撤销核对最新数据，只恢复本次操作涉及的字段；发生冲突时保留后续修改。

批量加减标签、收藏编辑保存和排序没有本次新增的撤销入口。编辑器可直接选择已有目录和标签，也能暂存新目录及上级，随收藏保存一次提交；取消不产生空目录。
