# Raven 01 高马尾头像 · Android 启动图标

基于 01 高马尾头像设计（B 探头）。彩色图标保留原画的黑发、豆豆眼和绯红羽饰，现役工程使用纯白 `#FFFFFF` 自适应背景层与 WebP 打包资源；主题图标用单色轮廓保留羽饰、眼睛和笑脸。

## 工程资源

实际打包资源位于 `app/src/main/res/`（`ic_launcher_background.xml` + `drawable-xxxhdpi/raven_portrait_foreground.webp` + `drawable-xxxhdpi/raven_portrait_monochrome.webp`），入口为 `@mipmap/ic_launcher` 和 `@mipmap/ic_launcher_round`。

本目录仅保留现役无损源稿与商店图，其余历史候选稿及冗余密度导出已归档至仓外：

- `res/drawable-xxxhdpi/raven_portrait_foreground.png`：无损 `432 × 432` 透明前景源图。
- `store/google-play-icon-512.png`：`512 × 512`、32 位 RGBA、sRGB 商店上传图。
- `source/raven-portrait-1024.png`：`1024 × 1024` 合成源稿，配套 `source/adaptive-background.svg`、`source/adaptive-monochrome.svg` 与 [遮罩及尺寸预览](preview.png)。

[Android 自适应图标规范](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive) · [Google Play 图标规范](https://developer.android.com/distribute/google-play/resources/icon-design-specifications)
