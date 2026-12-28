# 睡眠日记 App

当前阶段：**v0.7.5（`versionCode=14 / versionName=0.7.5`）**，已托管在 GitHub（`git@github.com:lion-kng/sleep-diary.git`）。0.7.3 将醒来原因「不适」拆分为「冷醒 / 肚子不舒服」，0.7.4 完成工程质量体检、进程级单例 DB/提醒协调器、防连点提交守卫、Android 12+ 数据提取禁备份规则与 Lint/PC 导入器健壮性修复，0.7.5 修复删除某天记录后无法重新新建/补记同日记录的软删除墓碑拦截问题（保留有效记录防误覆保护，同时对已删墓碑按 `revision + 1` 原地复活并与 PC 导入器无缝同步）。

## 当前版本速览（0.7.x 主观日记）

- 首页只留两个大按钮：**「准备入睡」**、**「睡醒了」**；底部三个页签：今天 / 记录 / 设置。
- 睡前点「准备入睡」→ 填「睡前感受」（现在有多困、脑子能静下来吗、为什么这个时间睡、睡醒后需要早起吗、前一天白天困不困，另有特殊情况标签和备注，全部可跳过）→ 点「开始睡觉 · 记下此刻」。
- 醒来点「睡醒了」→ 填「醒来感受」（昨晚睡得怎么样、醒来后恢复得怎么样、怎么醒的：自然醒 / 闹钟 / 被吵醒 / 冷醒 / 肚子不舒服 / 其他，睡眠困难可多选）→ 点「保存这一晚」。早期选过「不适」的旧记录打开时仍显示「不适（旧）」并保持读写/导出/导入兼容。还想继续睡就点「继续睡」回退本次醒来。
- 新增：**撤销本次打卡**、历史里的 **＋ 补记一晚**。
- 数据升级到 **schema 2**：原 32 个规范字段 + 9 个「主观感受」字段（`bedtime_sleepiness`, `mental_activity`, `bedtime_reason`, `prior_day_sleepiness`, `prior_wake_date`, `sleep_quality`, `rested`, `sleep_difficulties`, `special_tags`）= 41 字段；Room 数据库版本 2，带 1→2 迁移；旧 0.6.0 数据真机迁移验证通过。
- v2 导出的每晚 JSON 为 41 字段、CSV 为 41 列；PC 导入器同时兼容 v1（32 字段）和 v2（41 字段）ZIP（含 0.7.3 新增的 `cold` / `stomach_discomfort` 与旧值 `discomfort`），已验证真机导出 ZIP → PC 导入 → 新字段入库。
- 提醒改为两个：**睡前记录**（默认 22:30，可改时间；已开始睡觉后不再提醒）和 **醒后提醒保存**（点过「睡醒了」30 分钟后仍未保存时提醒一次）；旧 14:00 C 区提醒在当前版本停用。三个旧的开关/文案已不再对用户显示。
- 原有备份/恢复、归档、受控状态机、无 INTERNET/健康等权限保持不变；Android 12+ 同时通过 `data_extraction_rules` 显式禁止云备份与设备间传输；`trial_plan` 仍只 PC 支持，App 不生成/恢复。

## 新图标（0.7.2）

- 深靛紫夜空渐变底 + 奶油月牙 + 两枚暖色四角星 + 小星点；有圆形/圆角方形适配，Android 13+ 主题图标有单色层。预览：[icon_preview.png](图标设计/icon_preview.png)；文件和配色说明见 [图标设计/README.md](图标设计/README.md)、记录见 [开发记录_0.7.2_图标.md](开发记录_0.7.2_图标.md)。真机系统应用详情页已实际渲染显示新图标（截图 `project/logs/ui_appinfo_072.png`）。

## 关键文件

- [使用指南_0.7.1.md](使用指南_0.7.1.md)（每天怎么用，已同步 0.7.3–0.7.5 醒来原因选项、删后重记与现状）
- [开发记录_0.7.1_主观日记收尾.md](开发记录_0.7.1_主观日记收尾.md)（GPT 改了什么、DSH 补了什么、验收证据）
- [开发记录_0.7.2_图标.md](开发记录_0.7.2_图标.md)（图标设计与真机验证）
- [开发文档_v1.0.md](开发文档_v1.0.md)（原冻结版；0.6.0 交互改版和 0.7.0 主观改版在其上继续演进，差异见上面记录）
- 历史里程碑记录：`开发记录_M0.5.md`、`开发记录_M1.md`、`开发记录_M2.md`、`开发记录_M3.md`、`开发记录_M4.md`、`开发记录_真机M2-M4.md`
- 工程：`project/`；APK：`project/app/build/outputs/apk/debug/app-debug.apk`（当前 0.7.5）；PC 导入器：`project/pc/import_diary.py`；环境脚本：`env.ps1`
- Agent 协作与验收记录：`协作/`（001–019 为 0.5.x 及以前；0.7.x 收尾见 `020_DSH_接手GPT改版_0.7.1收尾.md`）

## 版本与测试（0.7.5）

- 版本：`versionCode=14 / versionName=0.7.5`；Git 远端 `git@github.com:lion-kng/sleep-diary.git`；新图标为矢量自适应图标（background/foreground/monochrome 三层，另含圆形入口）。`compileSdk=targetSdk=36`、`minSdk=26`；label 睡眠日记；无 INTERNET/健康/位置权限（沿用 0.5.x 已验证的权限口径，0.7.x 未新增依赖/权限）。
- Kotlin JVM：**121/121 通过（19 套件）**，`run_unit_tests.ps1` 全量执行；覆盖 schema 2 字段/表断言、`cold` / `stomach_discomfort` / `discomfort` 兼容、删除后重记/补记墓碑复活（revision 单调递增与跨会话 captures 往返）与有效记录保护。PC importer：**13/13 unittest 通过**（覆盖墓碑 rev=N → 复活 rev=N+1 与旧包不回退）。`lintDebug`：**0 error / 2 warnings**（仅余 `compose-bom` 与 `kotlinx-serialization-json` 两项受冻结工具链约束的依赖版本提示）。
- 真机：vivo V2507A（iQOO Z10 Turbo+）/ Android 16：0.6.0 → 0.7.0 覆盖安装与 Room 1→2 迁移验证通过，0.7.2 图标版已实机验收；0.7.5 保持 Room v2 与 debug 签名一致，支持 `adb install -r` 无损覆盖升级。

## 尚未完成

- M5 正式打包/签名、安装/隐私说明仍未做（目前是 debug 签名）。
- 到点真实响铃/Doze/BOOT 重排/精确闹钟授权弹窗/分享接收方读取等仍属已记录未验证项（见 `协作/019_DSH_真机M2-M4验收记录.md` 与 `开发记录_真机M2-M4.md`）。
- 旧 14:00 提醒、旧 A/B/C 三区完整表单在新版首页隐藏，仅在记录详情的「高级记录 · 旧版字段」保留；自动“可试 02/03”和两期趋势仍不在当前版本。

## 关联健康资料（只读）

- `E:\桌面\Health\睡眠\健康数据分析\改善睡眠调查\结论.md`、`给用户的总结.md`
- `E:\桌面\Health\睡眠\健康数据分析\改善睡眠调查\睡眠日记\`


