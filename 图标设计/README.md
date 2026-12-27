# 睡眠日记 App · 图标设计（0.7.2）

## 设计

「晚安月牙 + 星点」：深靛紫渐变夜空中一弯暖奶油色月牙，右上主星用暖杏色呼应首页的「睡醒了」按钮，右下小星用浅奶油色；底部两道很轻的夜色薄雾，保持睡眠感但不会抢主体。

- **月牙**：外圆圆心约 (45,48)、半径 25；用偏移的内圆 (55,43)、半径 22 做 evenOdd 挖空。
- **主星**：中心约 (77,34.2)，四角贝塞尔星形；**小星** 中心约 (82,57)；**点星** (64,75) 小圆点。
- 所有关键形状都在 108×108 自适应图标的安全区（约 21–87）内；月牙略偏左，给右上星留呼吸空间。
- 背景为 108×108 全出血（launcher 自己按圆/圆角方形裁切），前两层为透明矢量。
- 全部矢量，无位图，所以 mdpi→xxxhdpi 与不同 launcher 形状都清晰。

## 配色

| 用途 | 色值 |
|---|---|
| 夜空渐变 顶 → 中 → 底 | `#181A3B` → `#292957` → `#4B438F` |
| 月牙 | `#FFF0C9` |
| 月晕 | `#1CFFE8BA`（约 11% alpha） |
| 主星 | `#FFD9A8` |
| 小星 | `#FFEDC9` |
| 点星 | `#CCE7E4FF` |
| 底部夜雾 | `#17A69BD8`、`#0DFFFFFF` |
| 主题单色层 | 白色矢量（系统着色） |

## 工程文件

- `project/app/src/main/res/drawable/ic_launcher_background.xml` — 渐变底 + 夜雾 + 极淡小星
- `project/app/src/main/res/drawable/ic_launcher_foreground.xml` — 月晕 + 月牙 + 两颗星 + 点星
- `project/app/src/main/res/drawable/ic_launcher_monochrome.xml` — Android 13+ 主题图标单色剪影
- `project/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` — 自适应图标（background / foreground / monochrome）
- `project/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml` — 圆形入口引用同一套图层
- `project/app/src/main/AndroidManifest.xml` — `android:icon="@mipmap/ic_launcher"`、`android:roundIcon="@mipmap/ic_launcher_round"`

## 预览图（不是 App 运行时资源，供查看/分享）

| 文件 | 说明 |
|---|---|
| `icon_1024.png` | 圆角方形预览（1024） |
| `icon_round_1024.png` | 圆形预览（1024） |
| `icon_monochrome_1024.png` | 单色层预览（透明底白色） |
| `icon_preview.png` | 浅色/深色桌面并排预览（1280×700） |
| `render_icon.py` | 用 Pillow + numpy 重绘预览的脚本；几何/颜色与矢量一致。运行：`python render_icon.py` |

> 实际安装到手机的是矢量自适应图标（不是这些 PNG）；预览图仅作设计展示/归档。
