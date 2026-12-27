# 020 · DSH：接手 GPT 的 0.7.0「主观日记」改版并收尾为 0.7.1

- 接手现状：GPT 在 0.6.0（交互改版）上改到 0.7.0 一半（无交接文档；手机仍装 0.6.0；README 还是 0.5.2 口径）。已写详细差异见 `../开发记录_0.7.1_主观日记收尾.md`。
- DSH 已验证/完成：
  1. 0.7.0 编译（vCode9）；旧 0.6.0 手机数据先备份，覆盖安装 0.7.0 后真机 Room 1→2 迁移成功（user_version 2；1 夜、10 captures、2 会话、meta 保留；nights 38→47 列）。
  2. 新版真机流程通过：准备入睡→睡前感受→开始睡觉→睡醒了→醒来感受→改时间→保存这一晚→新 9 字段正确落库（`slight/racing/phone/sometimes/2026-12-23/fair/fresh/onset;early`）；无 FATAL。碰撞对话框不会自动覆盖旧记录。
  3. 真机 v2 ZIP 导出 + PC 临时导入成功（schema 2、41 字段、CSV 41 列）。
  4. 测试数据已撤销并恢复接管时 DB（12-23 一正式夜 + 20:27–20:36 候选；10 captures）。
  5. 收尾修复：QuickDiary 状态按钮文案、Settings/Backup 旧文案、DatabaseSchemaTest 的 schema 2 断言；版本升 0.7.1 (vCode10)。
  6. DSH 自动验证：Kotlin 116/116（19 套件，`-Force`）；lint 0 error/15 warnings；PC 10/10。APK 13,227,720 B，SHA-256 `63FDD74CBB25292DA17952A082E4C02D3B6656F13C20EE325A40CA1B53DD4E86`。
- 0.7.1 安装：用户点 vivo 授权后 `adb install -r` 成功（Success）；`dumpsys package` 确认 versionCode=10 / versionName=0.7.1，原数据保留。安装后手机锁屏，未复看新文案截图。
- 待办：M5 正式签名/说明，以及 019 中列出的真机提醒边界。

