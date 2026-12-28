# 睡眠日记 App · 工程（0.7.6 主观日记版）

> **当前版本 0.7.6（versionCode 15）**：已托管于 `git@github.com:lion-kng/sleep-diary.git`。0.7.x 关键变化：数据 schema 2（原 32 字段 + 9 个主观字段 = 41 字段）；Room v2（1→2 迁移）；首页「准备入睡 / 睡醒了」与「睡前感受 / 醒来感受」（0.7.3 将醒来原因「不适」拆分为「冷醒 / 肚子不舒服」，旧值 `discomfort` 保留兼容）；补记/撤销；提醒改为睡前记录 + 醒后保存提醒；0.7.2 新增自适应图标；0.7.4 完成进程级单例 DB/协调器、防连点守卫、Android 12+ 数据提取禁备份规则与 Lint/PC 导入器健壮性收口；0.7.5 修复软删除墓碑拦截同日重新记录/补记问题（仅拦截未删除有效记录，对已删墓碑按 `revision + 1` 原地复活并清除 `deleted_at`）；0.7.6 完成 P0 体验升级（醒来感受页去掉重复的「继续睡」「改时间」按钮并修复未点睡前直接点醒来后误触「继续睡」的时间提示异常、「＋ 补记」默认定位到最近未记录日期并支持切页/旋转保留草稿及未保存退出确认、睡前/醒来/补记表单支持软键盘自动避让且进入录入子页时隐藏底部导航栏防误切、详情页备注与数字编辑支持自动防抖保存并在右上角动态显示保存状态、冲突覆盖弹窗全部以中文展示差异项）。Room 仍维持 v2，无新增权限，纯离线/不诊断/无网络权限等隐私与医疗红线不变。**当前验证：Android JVM 单测 133/133、PC importer 13/13、lintDebug 0 error。** 详见上一级目录里的 `../README.md`、`../使用指南_0.7.1.md` 与历史记录 `../开发记录_0.7.1_主观日记收尾.md`、`../开发记录_0.7.2_图标.md`。
>
> 下面 M1–M4 章节是 0.5.2 之前写的历史实现说明与工具链记录；其中 “32 字段”“106 个测试”“CSV 32 列”“107”等计数都只对应历史版本，当前以本段为准。

当前包含 M1 数据层/纯函数/导出契约、M2 受控仓储/状态机/录入与历史界面、M3 本地提醒/权限引导/事实总览，以及 M4 完整 ZIP 快照导出/校验/恢复/分享/SAF 与 PC 导入器；v1.0 冻结文档是唯一规范。真机 M2–M4 冒烟已完成（未覆盖项见记录）。

> 2026-12-23 真机 M2–M4 冒烟已执行；最终真机验证版本 **0.5.2-m4 / versionCode 7**（分享缓存TTL清理、墓碑恢复后跨会话 captures 导出修复，Kotlin107测试）。见 `../开发记录_真机M2-M4.md`。真机未覆盖的到点提醒/Doze/BOOT等限制见该记录。

## 工具链（沿用 M0.5 已验证组合）

| 项 | 版本 |
|---|---|
| Gradle wrapper | 8.13（E 盘本地分发包） |
| Android Gradle Plugin | 8.13.2 |
| Kotlin／Compose 编译器插件／序列化插件 | 2.2.21 |
| Compose BOM | 2026.06.01（Compose UI 1.11.4、Material3 1.4.0） |
| Activity Compose | 1.12.4 |
| Room | 2.7.2（KSP 2.2.21-2.0.5，schema 已导出到 `app/schemas/`） |
| kotlinx.serialization-json | 1.9.0 |
| DataStore Preferences | 1.1.7（仅三个提醒开关与已消费 occurrence key；无健康正文） |
| JUnit | 4.13.2（仅 JVM 单元测试） |
| JDK | Oracle JDK 21（`E:\JAVA`） |
| Android SDK | compileSdk/targetSdk 36，minSdk 26，Build-Tools 36.0.0 |

Compose BOM 不用时间上最新的 2026.12.00：它们要求 compileSdk 37 + AGP 9.1，与冻结的 Android 16（API36）冲突；2026.06.01 是实测可用的最近一档。

## 构建

每次新 PowerShell 先设置环境（下载与缓存保持在 E 盘）：

```powershell
& "E:\桌面\Health\睡眠\睡眠日记App\env.ps1"
Set-Location "E:\桌面\Health\睡眠\睡眠日记App\project"
.\gradlew.bat assembleDebug --offline --no-daemon --console=plain
```

APK：`app\build\outputs\apk\debug\app-debug.apk`。工程位于中文路径，`gradle.properties` 中 `android.overridePathCheck=true` 允许 AGP 编译；因 `services.gradle.org` URL 校验在本机失败，wrapper 的 distributionUrl 指向 `E:\Android\gradle-8.13-bin.zip`。

## 单元测试

Gradle 8.13 在 Windows 上有已知 worker 编码缺陷（[gradle#30304](https://github.com/gradle/gradle/issues/30304)）：测试 worker 读取 UTF-8 的 `@argfile` 时用 ANSI 代码页，在中文工程路径下会报 `ClassNotFoundException`。这是运行器问题，不是测试失败。本工程提供 ASCII E 盘联接的包装脚本（会创建 `E:\Android\sleepdiary-m1-link`，源码仍在原目录）：

```powershell
& "E:\桌面\Health\睡眠\睡眠日记App\project\tools\run_unit_tests.ps1"
# 全量重新编译后运行：
& "E:\桌面\Health\睡眠\睡眠日记App\project\tools\run_unit_tests.ps1" -Clean
# 首次联网下载依赖时：
& "E:\桌面\Health\睡眠\睡眠日记App\project\tools\run_unit_tests.ps1" -Online
# 强制重跑全部任务、禁用构建缓存（验收用）：
& "E:\桌面\Health\睡眠\睡眠日记App\project\tools\run_unit_tests.ps1" -Clean -Force
```

不要直接在当前中文路径运行 `testDebugUnitTest`；测试任务的类路径会被 Gradle worker 误读。M1 的测试结果与详细命令见上一级 `开发记录_M1.md`，日志在 `logs/`。

## M1 代码结构

- `domain/`：`NightData` 32 字段模型；合同时间、截秒与日界线；字段归属/有符号分钟；净睡/估计入睡；A/B 分类；`filled/groupKnown/isComplete`；分组；`entry_no`/phase；`validateData`；capture schema 与校验。
- `data/DiaryRepository.kt`：所有状态转换的受控命令层；Mutex 串行＋单一 Room 事务，revision/tombstone/显式覆盖、capture 追加、幂等确认；`DiaryStore` 抽象与 `RoomDiaryStore`。
- `data/local/entity/`：`NightEntity`（`@Embedded NightData` + revision/删除/时间/内部 id、session_id）、`CaptureEntity`（完整 10 字段）、`NightDraftEntity`、`SleepSessionEntity`、`MetaEntity`。
- `data/local/dao/`、`SleepDiaryDatabase`：Room 2.7.2 数据层，`captures` 无 update/delete DAO，并由 SQLite 触发器拒绝 UPDATE/DELETE；schema 版本 1 导出在 `app/schemas/`。
- `export/`：`NightEnvelope`、`NightJson` 严格序列化/校验、`CsvProjection`（32列、UTF-8 BOM、CRLF、转义、tombstone 排除）、`GoldenSample` 合成样例。
- `ui/`：`DiaryViewModel`、今天页（IDLE/SLEEPING/CANDIDATE/RECORDED）、A/B/C 表单（含条件显示、unclear、留空、单选/多选）、历史列表、单夜详情/编辑/删除、完整度/缺项事实展示、显式冲突/墓碑对话框。
- `reminders/`：`ReminderPolicy`（A/C/wake 缺项、下一时点、fire-time 重检、去重/禁用/陈旧闹钟原因）、`ReminderCoordinator`（可注入端口的取消/重排/至多一次）、DataStore 设置/ledger、AlarmManager 调度（精确不可用降级非精确）、通知渠道/Boot/TimeChange Receiver、`ReminderRuntime`。
- `ui/SettingsScreen`：三提醒开关、通知权限请求与拒绝说明、可选精确闹钟、vivo/OriginOS 后台引导；`History` 增加第1周各组完整夜计数/并列/执行跳过事实总览。
- `export/`：`BackupArchive` 纯 ZIP 编解码/严格校验，`BackupFileManager` 缓存临时包→落盘读回→FileProvider/SAF；`ui/BackupScreen` 导出、明文警示、恢复预览/替换确认。ZIP 含全部当前修订/tombstone/captures/CSV/工作稿最小 schema；恢复事务保留 revision/deleted_at/captures/created_at，不恢复可选 trial_plan（App v1 无存储）。
- `pc/import_diary.py`：Python 3.12 标准库 PC 手动导入器，默认 `...\睡眠日记\导入\`→`...\睡眠日记\电脑端\`；ZIP/解压目录校验、安全隔离、按修订幂等/不回退/冲突隔离、再生 CSV/日志/DB。unittest 9 个；真实 App 合成 ZIP 样例：`samples/sleep_diary_export_20261222-232000-000_abc123.zip`。
- `app/src/test/`：106 个 JVM 单元测试（17套件，含 M4 BackupArchiveTest 8 + M1/M2/M3 全量回归）；`app/src/test/resources/golden/` 与 `samples/` 存放合成 JSON/CSV/ZIP。PC unittest 9 个；两类合计115个自动测试。

`samples/`：合成样例 `night_2026-12-23.json` 与 `sleep_diary.csv`；`diary_start_date=2026-12-19`，entry_no=5。只使用合成假数据，不含真实健康记录。

