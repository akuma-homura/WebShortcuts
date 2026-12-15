# CI #143 触控收藏改造：本地验收记录

验证日期：2026-12-15（Asia/Shanghai）。交互定义见 [TOUCH-UNIFIED-CI143.md](TOUCH-UNIFIED-CI143.md)。

## 基线与范围

- 基于 [Android CI #143](https://github.com/akuma-homura/WebShortcuts/actions/runs/49168652540) 对应提交 `70c2e38153fb057b9131579204c1ff08a3cca5f4` 的后续分支。
- 改造起点为 `feat/import-auto-grouping` 的 `22bacf417dd401097dd3d7f86112e82f643b5667`，已经验证 #143 提交是其祖先。保留这条分支中的层级 HTML 导入、自动分组、ZIP 备份和既有设计系统。
- 工作分支：`feat/touch-unified-ci143`。本记录描述本地验证结果，不能替代新的远程 CI 或设备实测结果。

## 已执行结果

| 验证 | 结果 |
| --- | --- |
| JVM / Robolectric 全量回归 | 53 个测试类，442 项通过，0 失败、0 错误、0 跳过 |
| Android Lint Debug | 0 错误，59 条警告；涉及依赖版本、旧目标 API、API 使用建议、组件参数及未使用资源 |
| Debug APK | 构建成功，`apksigner verify` 成功 |
| Release APK | R8 压缩与构建成功，产物未签名 |
| Android 设备测试 APK | 编译、打包成功；构建成功不代表设备测试已执行 |
| 发布保护脚本 | 15 项通过 |
| APK 实际权限 | Debug 和 Release 均检查通过：有网络权限，没有广泛存储或媒体读取权限 |
| 差异格式 | `git diff --check` 通过 |

全量测试已包含新交互和数据规则的用例：网页与文件夹拖动、手指落点、重复标签目标、取消拖动、固定整理栏、原子建夹并移入、位置与标签独立、撤销冲突保护、文件夹移动菜单，以及跨父目录搜索时的同级排序。三个拖拽测试类合计 23 项，属于上述 442 项的一部分。

首轮发现的三处问题已在最终全量重跑中消除：编译期间更新的目录排序代码需要重新编译；浏览器草稿测试在重置 Main 调度器前需要等待 ViewModel 任务结束；新建文件夹弹窗测试沿用仓库已有的 320dp Robolectric 配置，避免平台对话框测量不收敛。没有删除或跳过失败用例。

## 构建环境与复现

使用 Temurin JDK 17、Gradle 9.3.1、Android 37 编译平台及 Build Tools 36.0.0。Robolectric SDK 按仓库脚本中的校验清单准备。最终任务强制重新运行，129 个任务实际执行，构建成功。

```bash
./gradlew --no-daemon --rerun-tasks --continue --max-workers=2 \
  -Pkotlin.compiler.execution.strategy=in-process \
  :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest
python3 -m unittest discover -s .github/scripts/tests -v
```

测试报告位于 `app/build/reports/tests/testDebugUnitTest/`，JUnit XML 位于 `app/build/test-results/testDebugUnitTest/`，Lint 报告位于 `app/build/reports/lint-results-debug.html`。

权限验证读取 Build Tools 36.0.0 的 `aapt dump permissions` 输出。Debug 与 Release 都只声明网络权限及 AndroidX 的应用内部非导出接收器权限，没有 `READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`、`MANAGE_EXTERNAL_STORAGE` 或 `READ_MEDIA_*` 权限。

## 安装包校验

| 产物 | 字节数 | SHA-256 |
| --- | ---: | --- |
| Debug APK | 15,888,883 | `e4e16fe1938b7d9f2d1ae2c6eae5f6846455671a6df7e7f02f58b056d82550d3` |
| 未签名 Release APK | 3,200,471 | `2aed7ebdf3e85cef6b7119320005f2d987c3fe7abb6fb53ed6f871b12798853d` |
| Android 测试 APK | 1,367,443 | `f2d60e5feadb93cbae598a39b00484428919ad320af7042d8b6ff86096794102` |

Debug 产物为本地调试签名体验包。正式覆盖升级继续使用仓库原有签名链，版本号和发布配置保持原值。

## 尚需设备验收

本地容器没有 `/dev/kvm`。Android 35 x86_64 软件模拟器在 8 分钟内未能完成启动，已停止，因此本次没有设备测试通过记录或设备截图。需在具有硬件加速的仓库 Android 35 CI 或实际设备上运行设备测试，并按交互文档验收窄屏、大字体、长列表、键盘和 TalkBack 的实际体验。

## 撤销范围

已提供撤销：网页移动、文件夹移动、批量移动、拖放加标签、新建文件夹并移入。撤销核对最新数据，只恢复本次操作涉及的字段；发生冲突时保留后续修改。

批量加减标签、收藏编辑保存和排序没有本次新增的撤销入口。编辑器可直接选已有目录与已有标签，新建目录入口位于浏览页及拖放操作中。
