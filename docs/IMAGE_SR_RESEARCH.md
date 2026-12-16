# 阅读器图片超分 · QuickSRNet Small

## 阅读时的行为

全新安装默认关闭。阅读设置和阅读器快捷面板提供关闭、2×、4×，选择倍率会显示耗电和卡顿预警。引擎与模型分别确认下载，下载模型一次安装两个倍率。没有安装、设备不支持 Vulkan 或图片超过安全范围时保留原图。手动离线处理使用当前倍率，自动超分关闭时仍可手动按 2× 处理。

- 阅读器直接复用已解码的预览，滑动中也持续推理。先处理当前页和其余可见页，再沿阅读方向处理已加载的邻页。2× 最多提前两页，4× 最多一页。结果直接替换对应的预览，翻到处理中的邻页时沿用正在进行的任务。
- 同一时间仅做一次推理。跳出处理范围、切换倍率或关闭阅读器时取消旧任务，原生层在分块间检查取消。4× 使用独立权重，一次推理直接输出 4×。
- 缓存按站点、作品、页码、原图偏好、模型及倍率区分。无痕阅读跳过增强缓存。阅读中编码器繁忙时只保留内存结果，离线批处理等待写入。单张输出最多 1600 万像素，低内存机型最多 600 万像素，并受视口预算限制。超出时先缩小输入，无放大收益时保留预览。

## 模型和重建

[模型清单](../core/media/src/main/assets/raven_sr/model_catalog.json)锁定 Qualcomm [2×](https://github.com/quic/aimet-model-zoo/blob/develop/aimet_zoo_torch/quicksrnet/model/model_cards/quicksrnet_small_2x_w8a8.json) 和 [4×](https://github.com/quic/aimet-model-zoo/blob/develop/aimet_zoo_torch/quicksrnet/model/model_cards/quicksrnet_small_4x_w8a8.json) 的原始 FP32 检查点。下载量合计 689,530 字节。客户端校验文件大小和 SHA-256，仅提取固定的 8 个张量，按[网络定义](https://github.com/quic/aimet-model-zoo/blob/develop/aimet_zoo_torch/quicksrnet/model/models.py)生成 ncnn 文件，不执行 pickle。模型和 ncnn 引擎均不随 APK 分发。

[JNI 桥](../core/media/src/main/cpp/quick_sr.cpp)使用 200 px 分块、4 px 重叠、RGB 和 FP32。仓库保留 arm64-v8a 预编译桥。修改原生代码后在 Windows 上设置 ANDROID_HOME 并安装 NDK 28.2.13676358，再执行以下命令。

```powershell
.\tools\build-reader-sr.ps1
.\gradlew.bat :core:media:testDebugUnitTest --tests "*Upscale*" :feature:reader:testDebugUnitTest --tests "*ReaderUpscaleSchedulingTest"
```

## 基线实测与局限

以下数据来自 2026-12-16 基于 `947a29b7` 的独立实验，设备为 vivo V2520A，Adreno 830，Android 17。新阅读器的连续预处理策略已做虚拟时间测试，尚未在完整应用上复测帧率。

### 2× 位图调用

每个组合在新测试进程中先初始化引擎，再处理同一张灰度棋盘合成图。首轮包括首次模型执行开销，预热后取重复执行中位值。计时从传入位图至 2× 结果返回，另有约 29–42 ms 引擎初始化，不含网络、原图解码、编码写盘及 UI 上屏。检查了输出尺寸和深浅色块，不能据此判定漫画画质。

| 输入 | waifu2x 首轮 | QuickSRNet 首轮 | waifu2x 预热后 | QuickSRNet 预热后 |
|---|---:|---:|---:|---:|
| 384 × 512 | 1435 ms | 713 ms | 255 ms | 29 ms |
| 768 × 1024 | 2171 ms | 848 ms | 1021 ms | 102 ms |
| 900 × 1200 | 3260–3311 ms | 992 ms | 1926 ms 左右 | 164 ms |

前两组 waifu2x 每组 3 次预热后测量，QuickSRNet 每组 5 次。900 × 1200 的 waifu2x 长批次多次中断，改用两次成功的独立短批次，每批只测一次预热后耗时，设备负载与另外两组可能不同。QuickSRNet 在该尺寸也有一次 422 ms 的慢样本。中断批次未纳入表格，不能据此判断大图稳定性或精确加速比。

### 连续滚动测试

独立测试页用同一张 768 × 1024 合成图持续滚动。后台串行运行已预热的 2× 推理，输出用完即释放。每段取第 150–2450 ms 的 [Android FrameMetrics](https://developer.android.com/reference/android/view/FrameMetrics)，相邻记录的预期 VSYNC 中位间隔约 11.09 ms。以 `TOTAL_DURATION > DEADLINE` 计超期。以下为同一次前台测试的连续四段。

| 顺序 | 已记录帧 | 超期帧 | 丢失的指标回调 | 帧总耗时 P95 | 相邻采样 VSYNC 间隔 P95 |
|---|---:|---:|---:|---:|---:|
| 关闭，开始 | 208 | 0 | 0 | 2.06 ms | 11.09 ms |
| waifu2x | 149 | 32 | 19 | 98.96 ms | 33.26 ms |
| QuickSRNet | 207 | 0 | 0 | 18.65 ms | 11.09 ms |
| 关闭，结束 | 207 | 0 | 0 | 16.14 ms | 11.09 ms |

在这台手机的测试场景中，后台运行原模型已能造成明显的帧超期。轻量模型降低了干扰。两段关闭组的帧总耗时不同，且原模型丢失了 19 条指标回调，不能将采样间隔或回调丢失量直接换成屏幕掉帧率。没有把增强结果替换到滚动页面，也没有经过 Compose 阅读器、网络、缓存压缩和真实手势。单次未发现超期不能保证正式版零卡顿。

### 原生 2× 与 4× 对照

使用 [Qualcomm 发布的 4× 模型卡](https://github.com/quic/aimet-model-zoo/blob/develop/aimet_zoo_torch/quicksrnet/model/model_cards/quicksrnet_small_4x_w8a8.json) 指定的浮点权重，最后一层输出 48 通道，接 4× PixelShuffle。桌面 ncnn 输出与独立 NumPy 计算的最大绝对误差为 0.00000143。手机端用独立 NDK 程序调用项目同一份 arm64 ncnn 1.0.20261020，Vulkan、FP32、200 px 分块、4 px 重叠，计入 RGBA 转换、输出分配、推理、读回和拼接。连续 2× 的第二轮处理完整的中间结果。

| 输入 | 直接 2× | 直接 4× | 连做两次 2× | 4× 单张输出内存 |
|---|---:|---:|---:|---:|
| 384 × 512 | 25 ms | 68 ms | 188 ms | 12 MiB |
| 768 × 1024 | 154 ms | 344 ms | 748 ms | 48 MiB |
| 900 × 1200 | 211 ms | 411 ms | 未测 | 65.9 MiB |

表内为预热后中位数。前两种尺寸各反转执行顺序复测一次，直接 2× 和 4× 各 10 次。其余有数据的组合各 3 次。768 × 1024 直接 4× 加载模型到首次返回耗时约 666–678 ms。这里的 2× 对照使用同一原生程序，和上文 Android 位图桥的测试条件不同。此次没有测 4× 的滑动帧时间，也没有测出完整页面上屏延迟。

### 数值检查

本次安装器从两份真实检查点生成的模型文件，与原生实测时使用的文件逐字节相同。桌面 Vulkan 将同一组随机 RGB 输入（57 × 37）放大，与 NumPy 独立卷积、裁剪和 PixelShuffle 的最大绝对误差分别约为 0.00000247 和 0.00000173。

**速度有画质代价。** 用已知的黑白斜线做数值检查，周期 16 px、斜率 0.375，先按 2 × 2 均值降采样，再放大并去掉外圈 16 px。在 0–1 范围，1 px 线的平均绝对误差分别是 0.01583 和 0.05564，3 px 线为 0.00904 和 0.04890，均为 waifu2x 更低。这两种合成信号只能检验特定细线的复原，不能代表漫画、文字和照片的主观效果。
