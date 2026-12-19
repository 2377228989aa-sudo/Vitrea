# Vitrea

<p align="center">
  <img src="docs/icon-preview.png" width="160" alt="Vitrea icon">
</p>

<p align="center">
  <b>把照片吸进灵动岛，再以像素拼贴重现。</b>
</p>

**Vitrea**（拉丁文：*玻璃质的、透明的*）是一款 Android 动效实验 App，
灵感来自 iOS 灵动岛与液态玻璃（Liquid Glass）设计语言。它把一整条
动画链路做成了可以亲手玩的交互：

选一张或多张照片 → 点下按钮，卡片自上而下粒子消解，粒子带状汇入
顶部液态玻璃灵动岛，岛下缘泛起水波形变，照片的多色光圈沿岛轮廓
蔓延、越吸越浓 → 水滴落下，真实水波纹在海报表面扩散 → 照片以
像素拼贴海报的形式重新出现。

*A liquid-glass dynamic-island animation experiment for Android: photos
dissolve into particles, stream into the island, then reappear as a
pixel-collage poster under a real water-ripple transition.*

## ✨ 效果链路

1. **选图** — 首页卡片点按选图（系统 Photo Picker，单选 / 多选最多
   12 张），左右滑动切换；背景像素颗粒按居中图片取色、流动变色，
   卡片带重力感应倾斜。
2. **粒子吸入** — 点下方按钮，所有卡片同时自上而下锯齿消解，粒子
   从消解前锋脱落、颜色直接采样照片本身，沿岛下缘吸入口带状汇入
   （不汇成单点）；岛下缘随吸入泛起小幅水波形变，被吸入的粒子
   沉积成照片多色交织的光圈，从形变处向四周蔓延、越吸越浓。
   伴随合成音效与轻微震动。
3. **水波转场** — 吸收完成后水滴落到顶部按钮，解析波高场驱动的
   真实水波纹（反射 + 波动）在海报表面扩散开来。
4. **像素拼贴海报** — 上半原画、下半像素拼贴，逐列取色渐变、
   无分界线；像素成簇升起成柱再降下；像素层单独带重力感应
   （以图片中心为支点）。可保存像素画或整页海报到相册，也可分享。
5. **展开画廊 / 历史 / 收藏夹** — 主页面下拉，灵动岛原地 morph
   展开画廊（左右窄条始终露出）；历史与分享为液态玻璃展开页，
   四周铺满并适配屏幕圆角；长按像素画整张拖入灵动岛收藏夹，
   夹内像素图横向排列、带像素柱动画，超过三张从左侧堆叠。

全局交互元素使用液态玻璃材质（真实背景采样与折射），不是半透明
贴图。

## 📥 下载

预编译 APK 见 [`releases/`](releases/)，当前版本 **v6.9.1**。

- 系统要求：Android 8.0（API 26）及以上
- 水波纹 Shader 与液态玻璃折射在 Android 13（API 33）及以上
  效果完整，低版本自动降级（CPU 网格水波 / mochi 玻璃）

> 这是动效演示 App：照片只在本机处理，不联网、不上传任何数据。

## 🛠 技术

- **Kotlin + Jetpack Compose**，粒子 / 形变 / 海报由单 Canvas 绘制
- [mochi-compose](https://github.com/feice11/mochi-compose) 0.5.0 —
  液态玻璃组件与灵动岛形态
- [Kyant0 Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)
  1.0.6 — 全局液态玻璃真实折射
- **AGSL RuntimeShader** 水波纹（API 33+），低版本 CPU 网格降级
- 合成音效（无音频资源文件，代码生成）与触感反馈同步动画节奏

逐版开发记录见 [DEVLOG.md](DEVLOG.md)，动画逐帧拆解见
[ANALYSIS.md](ANALYSIS.md)。

## 🔨 从源码构建

需要 JDK 17 与 Android SDK 36（Gradle 9.3 / AGP 9.0.1 / Kotlin 2.3.21）。

```bash
./gradlew assembleRelease
```

签名说明：仓库**不包含**签名密钥。若根目录存在 `debug.keystore`
会被自动使用，否则回退到 Android 默认 debug 签名——自行构建的 APK
与发布版签名不同，无法覆盖安装，请先卸载再装。

## 📄 License

[MIT](LICENSE)
